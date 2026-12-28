package com.createdatacenters.client;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Generic safetensors transformer inference engine for Hugging Face *ForCausalLM models.
 *
 * Supported families (auto-detected from config.json + tensor names):
 *  - Llama / Mistral / Qwen2 / Qwen3 / Gemma / Gemma2 / Phi3 / StableLM-style decoder stacks
 *    (RMSNorm, RoPE + scaling, GQA, SwiGLU/GeGLU/fused qkv/fused gate_up, optional qk-norm,
 *     Gemma norm offsets and logit softcapping, attention biases)
 *  - GPT-2 (LayerNorm with bias, Conv1D transposed weights, learned positions, GELU)
 *  - petuh-mythos (custom GPT: learned positions, LayerNorm, fused QKV, standard GELU MLP)
 *
 * Weights are stored quantized per-row to int8 for linear projections and F16/BF16/FP32 for
 * embeddings/lm_head to keep memory reasonable inside Minecraft.
 */
public final class DcosLlmModel {
    private DcosLlmModel() {}

    public static final class TensorMeta {
        public final String name;
        public final String dtype;
        public final int[] shape;
        public final long start;
        public final long end;
        public final int byteLength;
        TensorMeta(String name, String dtype, int[] shape, long start, long end) {
            this.name = name;
            this.dtype = dtype;
            this.shape = shape;
            this.start = start;
            this.end = end;
            long elems = 1;
            for (int s : shape) elems *= s;
            this.byteLength = (int) Math.min(Integer.MAX_VALUE, elems * dtypeBytes(dtype));
        }
    }

    public static int dtypeBytes(String dtype) {
        return switch (dtype == null ? "" : dtype.toUpperCase(Locale.ROOT)) {
            case "F32" -> 4;
            case "F16", "BF16" -> 2;
            default -> 0;
        };
    }

    public static Map<String, TensorMeta> parseHeader(byte[] headerOnlyBytes) throws DcosLlm.LlmException {
        ByteBuffer buf = ByteBuffer.wrap(headerOnlyBytes).order(ByteOrder.LITTLE_ENDIAN);
        return parseHeader(buf);
    }

    public static Map<String, TensorMeta> parseHeader(ByteBuffer file) throws DcosLlm.LlmException {
        ByteBuffer buf = file.duplicate().order(ByteOrder.LITTLE_ENDIAN);
        if (buf.limit() < 8) throw new DcosLlm.LlmException("invalid safetensors file");
        long headerLen = buf.getLong(0);
        if (headerLen <= 0 || headerLen > 100_000_000L || headerLen > buf.limit() - 8) {
            throw new DcosLlm.LlmException("invalid safetensors header length");
        }
        byte[] hb = new byte[(int) headerLen];
        ByteBuffer slice = buf.duplicate();
        slice.position(8);
        slice.get(hb);
        JsonObject root;
        try {
            root = JsonParser.parseString(new String(hb, StandardCharsets.UTF_8)).getAsJsonObject();
        } catch (Exception e) {
            throw new DcosLlm.LlmException("invalid safetensors header JSON");
        }
        long dataBase = 8 + headerLen;
        Map<String, TensorMeta> out = new LinkedHashMap<>();
        for (Map.Entry<String, JsonElement> e : root.entrySet()) {
            String name = e.getKey();
            if (name.equals("__metadata__") || !e.getValue().isJsonObject()) continue;
            JsonObject o = e.getValue().getAsJsonObject();
            String dtype = o.has("dtype") ? o.get("dtype").getAsString() : "";
            JsonArray sh = o.getAsJsonArray("shape");
            int[] shape = new int[sh.size()];
            for (int i = 0; i < shape.length; i++) shape[i] = sh.get(i).getAsInt();
            JsonArray off = o.getAsJsonArray("data_offsets");
            long start = dataBase + off.get(0).getAsLong();
            long end = dataBase + off.get(1).getAsLong();
            out.put(name, new TensorMeta(name, dtype, shape, start, end));
        }
        return out;
    }

    // --- config -------------------------------------------------------------------------------

    public enum Activation { SILU, GELU_EXACT, GELU_TANH }

    public static final class LlmConfig {
        public String modelType = "";
        public String architecture = "";
        public int vocabSize;
        public int nPositions;
        public int hidden;
        public int nLayer;
        public int nHead;
        public int nKvHead;
        public int headDim;
        public int intermediate;
        public float normEps = 1e-5f;
        public float ropeTheta = 10000f;
        public boolean ropeInterleaved = false;
        public float partialRotary = 1.0f;
        public JsonObject ropeScaling;
        public Activation activation = Activation.SILU;
        public boolean gemmaNormOffset = false;
        public float embedScale = 1f;
        public float attnSoftcap = 0f;
        public float finalSoftcap = 0f;
        public float queryPreAttnScalar = 0f;
        public String hiddenActName = "";

        public boolean hasRope() {
            return !"petuh".equalsIgnoreCase(modelType) && !"gpt2".equalsIgnoreCase(modelType);
        }

        public static LlmConfig fromJson(JsonObject o) {
            LlmConfig c = new LlmConfig();
            c.modelType = str(o, "model_type", "");
            if (o.has("architectures") && o.get("architectures").isJsonArray()) {
                JsonArray a = o.getAsJsonArray("architectures");
                if (a.size() > 0 && a.get(0).isJsonPrimitive()) c.architecture = a.get(0).getAsString();
            }
            c.vocabSize = getInt(o, new String[]{"vocab_size"}, 0);
            c.nPositions = getInt(o, new String[]{"max_position_embeddings", "n_positions", "max_seq_len"}, 2048);
            c.hidden = getInt(o, new String[]{"hidden_size", "d_model", "n_embd"}, 0);
            c.nLayer = getInt(o, new String[]{"num_hidden_layers", "n_layer", "n_layers"}, 0);
            c.nHead = getInt(o, new String[]{"num_attention_heads", "n_head", "n_heads"}, 0);
            c.headDim = getInt(o, new String[]{"head_dim"}, 0);
            if (c.headDim <= 0 && c.nHead > 0 && c.hidden > 0) c.headDim = c.hidden / c.nHead;
            c.nKvHead = getInt(o, new String[]{"num_key_value_heads", "n_kv_heads", "multi_query_group_num"}, c.nHead);
            c.intermediate = getInt(o, new String[]{"intermediate_size", "n_ff", "n_inner", "ffn_dim"}, 0);
            if (c.intermediate <= 0 && c.hidden > 0) c.intermediate = 4 * c.hidden;
            if (c.vocabSize <= 0 || c.hidden <= 0 || c.nLayer <= 0 || c.nHead <= 0 || c.headDim <= 0) {
                throw new IllegalArgumentException("missing transformer dimensions in config.json");
            }
            c.normEps = getFloat(o, new String[]{"rms_norm_eps", "layer_norm_eps", "layer_norm_epsilon", "norm_epsilon"}, 1e-5f);
            c.ropeTheta = getFloat(o, new String[]{"rope_theta"}, 10000f);
            if (o.has("rope_interleaved") && o.get("rope_interleaved").isJsonPrimitive()) {
                c.ropeInterleaved = o.get("rope_interleaved").getAsBoolean();
            }
            c.partialRotary = getFloat(o, new String[]{"partial_rotary_factor"}, 1.0f);
            if (o.has("rope_scaling") && o.get("rope_scaling").isJsonObject()) {
                c.ropeScaling = o.getAsJsonObject("rope_scaling");
            } else if (o.has("rope_scaling") && o.get("rope_scaling").isJsonPrimitive()) {
                String type = o.get("rope_scaling").getAsString();
                if (type != null && !type.isEmpty() && !type.equalsIgnoreCase("null")) {
                    JsonObject rs = new JsonObject();
                    rs.addProperty("type", type);
                    c.ropeScaling = rs;
                }
            }
            String typeLower = c.modelType.toLowerCase(Locale.ROOT);
            c.gemmaNormOffset = typeLower.equals("gemma") || typeLower.equals("gemma2")
                    || c.architecture.startsWith("Gemma");
            if (c.gemmaNormOffset) c.embedScale = (float) Math.sqrt(c.hidden);
            String act = str(o, "hidden_act", str(o, "activation_function", str(o, "hidden_activation", "")));
            c.hiddenActName = act.toLowerCase(Locale.ROOT);
            if (act.isEmpty()) {
                c.activation = (typeLower.equals("gpt2") || typeLower.equals("gpt_bigcode")) ? Activation.GELU_TANH : Activation.SILU;
            } else {
                c.activation = switch (c.hiddenActName) {
                    case "silu", "swish" -> Activation.SILU;
                    case "gelu" -> Activation.GELU_EXACT;
                    case "gelu_new", "gelu_pytorch_tanh", "gelu_fast", "gelu_approximate" -> Activation.GELU_TANH;
                    default -> Activation.SILU;
                };
            }
            if (typeLower.equals("gpt2")) c.activation = Activation.GELU_TANH;
            if (typeLower.equals("gemma") || typeLower.equals("gemma2")) c.activation = Activation.GELU_TANH;
            c.attnSoftcap = getFloat(o, new String[]{"attn_logit_softcapping"}, 0f);
            c.finalSoftcap = getFloat(o, new String[]{"final_logit_softcapping"}, 0f);
            c.queryPreAttnScalar = getFloat(o, new String[]{"query_pre_attn_scalar"}, 0f);
            return c;
        }

        private static String str(JsonObject o, String key, String def) {
            if (!o.has(key) || !o.get(key).isJsonPrimitive()) return def;
            return o.get(key).getAsString();
        }

        private static int getInt(JsonObject o, String[] keys, int def) {
            for (String k : keys) {
                if (!o.has(k) || !o.get(k).isJsonPrimitive()) continue;
                try { return o.get(k).getAsInt(); } catch (Exception ignored) {}
            }
            return def;
        }

        private static float getFloat(JsonObject o, String[] keys, float def) {
            for (String k : keys) {
                if (!o.has(k) || !o.get(k).isJsonPrimitive()) continue;
                try { return o.get(k).getAsFloat(); } catch (Exception ignored) {}
            }
            return def;
        }
    }

    // --- layout detection ---------------------------------------------------------------------

    public enum Layout { PETUH, GPT2, LLAMA }

    public static final class DetectedLayout {
        public final Layout layout;
        public final String layerPrefix;
        DetectedLayout(Layout layout, String layerPrefix) {
            this.layout = layout;
            this.layerPrefix = layerPrefix;
        }
    }

    public static DetectedLayout detectLayout(Set<String> names, LlmConfig cfg) throws DcosLlm.LlmException {
        if (names.contains("tok_emb.weight") && names.contains("blocks.0.qkv.weight") && names.contains("pos_emb.weight")) {
            return new DetectedLayout(Layout.PETUH, "blocks.");
        }
        if (names.contains("transformer.wte.weight") && names.contains("transformer.h.0.attn.c_attn.weight")) {
            return new DetectedLayout(Layout.GPT2, "transformer.h.");
        }
        if (names.contains("wte.weight") && names.contains("h.0.attn.c_attn.weight")) {
            return new DetectedLayout(Layout.GPT2, "h.");
        }
        for (String name : names) {
            int idx = name.indexOf("layers.0.");
            if (idx < 0) continue;
            if (name.endsWith("layers.0.self_attn.q_proj.weight") || name.endsWith("layers.0.self_attn.qkv_proj.weight")) {
                String prefix = name.substring(0, idx) + "layers.";
                return new DetectedLayout(Layout.LLAMA, prefix);
            }
        }
        throw new DcosLlm.LlmException("unsupported model architecture/layout (supported: Llama/Qwen2/Qwen3/Mistral/Gemma/Gemma2/Phi3-style, GPT-2, petuh)");
    }

    // --- dense / quantized matrices -----------------------------------------------------------

    private interface Matrix {
        int rows();
        int cols();
        void matVec(float[] out, float[] x);
        void row(int index, float[] out);
    }

    private static final class FloatMatrix implements Matrix {
        final float[] data;
        final int rows, cols;
        FloatMatrix(float[] data, int rows, int cols) { this.data = data; this.rows = rows; this.cols = cols; }
        public int rows() { return rows; }
        public int cols() { return cols; }
        public void matVec(float[] out, float[] x) {
            int c = cols;
            for (int r = 0; r < rows; r++) {
                int base = r * c;
                float s = 0f;
                int i = 0;
                for (; i + 3 < c; i += 4) {
                    s += data[base + i] * x[i] + data[base + i + 1] * x[i + 1]
                            + data[base + i + 2] * x[i + 2] + data[base + i + 3] * x[i + 3];
                }
                for (; i < c; i++) s += data[base + i] * x[i];
                out[r] = s;
            }
        }
        public void row(int index, float[] out) {
            System.arraycopy(data, index * cols, out, 0, cols);
        }
    }

    private static final float[] HALF_TABLE = buildHalfTable();
    private static final float[] BF16_TABLE = buildBf16Table();

    private static float[] buildHalfTable() {
        float[] t = new float[65536];
        for (int u = 0; u < 65536; u++) {
            int s = (u & 0x8000) << 16;
            int e = (u >> 10) & 0x1f;
            int f = u & 0x3ff;
            if (e == 0) {
                if (f == 0) t[u] = Float.intBitsToFloat(s);
                else {
                    float v = f * 5.960464477539063e-8f;
                    t[u] = s != 0 ? -v : v;
                }
            } else if (e == 31) {
                t[u] = Float.intBitsToFloat(s | 0x7f800000 | (f << 13));
            } else {
                t[u] = Float.intBitsToFloat(s | ((e + 112) << 23) | (f << 13));
            }
        }
        return t;
    }

    private static float[] buildBf16Table() {
        float[] t = new float[65536];
        for (int u = 0; u < 65536; u++) t[u] = Float.intBitsToFloat(u << 16);
        return t;
    }

    private static final class HalfMatrix implements Matrix {
        final short[] data;
        final float[] table;
        final int rows, cols;
        HalfMatrix(short[] data, boolean bf16, int rows, int cols) {
            this.data = data;
            this.table = bf16 ? BF16_TABLE : HALF_TABLE;
            this.rows = rows;
            this.cols = cols;
        }
        public int rows() { return rows; }
        public int cols() { return cols; }
        public void matVec(float[] out, float[] x) {
            int c = cols;
            float[] tbl = table;
            short[] d = data;
            for (int r = 0; r < rows; r++) {
                int base = r * c;
                float s = 0f;
                int i = 0;
                for (; i + 3 < c; i += 4) {
                    s += tbl[d[base + i] & 0xFFFF] * x[i]
                            + tbl[d[base + i + 1] & 0xFFFF] * x[i + 1]
                            + tbl[d[base + i + 2] & 0xFFFF] * x[i + 2]
                            + tbl[d[base + i + 3] & 0xFFFF] * x[i + 3];
                }
                for (; i < c; i++) s += tbl[d[base + i] & 0xFFFF] * x[i];
                out[r] = s;
            }
        }
        public void row(int index, float[] out) {
            int base = index * cols;
            for (int i = 0; i < cols; i++) out[i] = table[data[base + i] & 0xFFFF];
        }
    }

    private static final class QuantMatrix implements Matrix {
        final byte[] q;
        final float[] scale;
        final int rows, cols;
        QuantMatrix(byte[] q, float[] scale, int rows, int cols) {
            this.q = q;
            this.scale = scale;
            this.rows = rows;
            this.cols = cols;
        }
        public int rows() { return rows; }
        public int cols() { return cols; }
        public void matVec(float[] out, float[] x) {
            int c = cols;
            byte[] w = q;
            for (int r = 0; r < rows; r++) {
                int base = r * c;
                float s = 0f;
                int i = 0;
                for (; i + 3 < c; i += 4) {
                    s += (float) w[base + i] * x[i]
                            + (float) w[base + i + 1] * x[i + 1]
                            + (float) w[base + i + 2] * x[i + 2]
                            + (float) w[base + i + 3] * x[i + 3];
                }
                for (; i < c; i++) s += (float) w[base + i] * x[i];
                out[r] = s * scale[r];
            }
        }
        public void row(int index, float[] out) {
            int base = index * cols;
            float sc = scale[index];
            for (int i = 0; i < cols; i++) out[i] = q[base + i] * sc;
        }
    }

    // --- weight reader ------------------------------------------------------------------------

    private static final class WeightReader {
        final ByteBuffer buf;
        final Map<String, TensorMeta> header;

        WeightReader(ByteBuffer buf, Map<String, TensorMeta> header) {
            this.buf = buf.duplicate().order(ByteOrder.LITTLE_ENDIAN);
            this.header = header;
        }

        boolean has(String name) {
            return header.containsKey(name);
        }

        TensorMeta meta(String name) throws DcosLlm.LlmException {
            TensorMeta m = header.get(name);
            if (m == null) throw new DcosLlm.LlmException("missing tensor " + name);
            return m;
        }

        private float value(TensorMeta m, int elemIndex) throws DcosLlm.LlmException {
            long abs = m.start + (long) elemIndex * dtypeBytes(m.dtype);
            if (abs < 0 || abs + dtypeBytes(m.dtype) > buf.limit()) {
                throw new DcosLlm.LlmException("tensor " + m.name + " is out of range");
            }
            int pos = (int) abs;
            return switch (m.dtype.toUpperCase(Locale.ROOT)) {
                case "F32" -> buf.getFloat(pos);
                case "BF16" -> BF16_TABLE[buf.getShort(pos) & 0xFFFF];
                case "F16" -> HALF_TABLE[buf.getShort(pos) & 0xFFFF];
                default -> throw new DcosLlm.LlmException("unsupported weight dtype " + m.dtype + " for " + m.name);
            };
        }

        float[] loadVector(String name) throws DcosLlm.LlmException {
            TensorMeta m = meta(name);
            int n = 1;
            for (int s : m.shape) n *= s;
            if (dtypeBytes(m.dtype) == 0) throw new DcosLlm.LlmException("unsupported dtype " + m.dtype + " for " + name);
            if (m.byteLength != n * dtypeBytes(m.dtype)) throw new DcosLlm.LlmException("invalid tensor size for " + name);
            float[] out = new float[n];
            for (int i = 0; i < n; i++) out[i] = value(m, i);
            return out;
        }

        Matrix loadDense(String name) throws DcosLlm.LlmException {
            TensorMeta m = meta(name);
            if (m.shape.length != 2) throw new DcosLlm.LlmException("expected 2D tensor " + name);
            int rows = m.shape[0];
            int cols = m.shape[1];
            int n = rows * cols;
            String dt = m.dtype.toUpperCase(Locale.ROOT);
            if (dt.equals("F32")) {
                float[] data = new float[n];
                for (int i = 0; i < n; i++) data[i] = value(m, i);
                return new FloatMatrix(data, rows, cols);
            }
            if (dt.equals("F16") || dt.equals("BF16")) {
                short[] data = new short[n];
                boolean bf16 = dt.equals("BF16");
                for (int i = 0; i < n; i++) {
                    int pos = (int) (m.start + (long) i * 2);
                    short raw = buf.getShort(pos);
                    if (dt.equals("BF16")) data[i] = raw;
                    else data[i] = raw;
                }
                return new HalfMatrix(data, bf16, rows, cols);
            }
            throw new DcosLlm.LlmException("unsupported dtype " + m.dtype + " for " + name);
        }

        QuantMatrix loadQuant(String name, int rowStart, int rowCount) throws DcosLlm.LlmException {
            TensorMeta m = meta(name);
            if (m.shape.length != 2) throw new DcosLlm.LlmException("expected 2D tensor " + name);
            if (dtypeBytes(m.dtype) == 0) throw new DcosLlm.LlmException("unsupported dtype " + m.dtype + " for " + name);
            int totalRows = m.shape[0];
            int cols = m.shape[1];
            if (rowStart < 0 || rowCount <= 0 || rowStart + rowCount > totalRows) {
                throw new DcosLlm.LlmException("invalid row slice for " + name);
            }
            byte[] q = new byte[rowCount * cols];
            float[] scale = new float[rowCount];
            float[] rowVals = new float[cols];
            for (int r = 0; r < rowCount; r++) {
                int srcRow = rowStart + r;
                int base = r * cols;
                float maxAbs = 0f;
                for (int i = 0; i < cols; i++) {
                    float v = value(m, srcRow * cols + i);
                    rowVals[i] = v;
                    float av = Math.abs(v);
                    if (av > maxAbs) maxAbs = av;
                }
                float sc = maxAbs / 127f;
                if (sc <= 0f) sc = 1f;
                scale[r] = sc;
                for (int i = 0; i < cols; i++) {
                    int quant = Math.round(rowVals[i] / sc);
                    if (quant > 127) quant = 127;
                    if (quant < -127) quant = -127;
                    q[base + i] = (byte) quant;
                }
            }
            return new QuantMatrix(q, scale, rowCount, cols);
        }

        /** Loads a PyTorch Conv1D weight stored as [in, out] and transposes it to [out, in]. */
        QuantMatrix loadQuantTransposed(String name) throws DcosLlm.LlmException {
            TensorMeta m = meta(name);
            if (m.shape.length != 2) throw new DcosLlm.LlmException("expected 2D tensor " + name);
            if (dtypeBytes(m.dtype) == 0) throw new DcosLlm.LlmException("unsupported dtype " + m.dtype + " for " + name);
            int inDim = m.shape[0];
            int outDim = m.shape[1];
            byte[] q = new byte[outDim * inDim];
            float[] scale = new float[outDim];
            float[] rowVals = new float[inDim];
            for (int o = 0; o < outDim; o++) {
                int base = o * inDim;
                float maxAbs = 0f;
                for (int i = 0; i < inDim; i++) {
                    float v = value(m, i * outDim + o);
                    rowVals[i] = v;
                    float av = Math.abs(v);
                    if (av > maxAbs) maxAbs = av;
                }
                float sc = maxAbs / 127f;
                if (sc <= 0f) sc = 1f;
                scale[o] = sc;
                for (int i = 0; i < inDim; i++) {
                    int quant = Math.round(rowVals[i] / sc);
                    if (quant > 127) quant = 127;
                    if (quant < -127) quant = -127;
                    q[base + i] = (byte) quant;
                }
            }
            return new QuantMatrix(q, scale, outDim, inDim);
        }
    }

    // --- model math ---------------------------------------------------------------------------

    private enum NormStyle { LAYER, RMS, RMS_GEMMA }

    private static final class Layer {
        float[] norm1W, norm1B, norm2W, norm2B;
        Matrix qW, kW, vW, oW;
        float[] qB, kB, vB, oB;
        float[] qNormW, kNormW;
        Matrix gateW, upW, downW;
        float[] gateB, upB, downB;
        boolean gated;
    }

    public static final class Model {
        private static final int MAX_LOCAL_CONTEXT = 2048;
        private final LlmConfig cfg;
        private final int maxContext;
        private final int hidden, nLayer, nHead, nKvHead, headDim, qDim, kvDim;
        private final boolean hasRope, learnedPos, gemmaNormOffset;
        private final NormStyle normStyle;
        private final Activation activation;
        private final float embedScale, attnSoftcap, finalSoftcap, attnScale;
        private final Matrix embed, lmHead, posEmb;
        private final float[] lmHeadB;
        private final float[] finalNormW, finalNormB;
        private final Layer[] layers;
        private final float[][] kCache, vCache;
        private final float[] invFreq;
        private final float[] cosBuf, sinBuf;
        private final float[] x, norm, q, k, v, attn, oProj, mlpGate, mlpUp, mlpDown, logits, scores, probs, sortedProbs;
        private final int vocab;
        private final boolean ropeInterleaved;
        private final int rotaryHalf;
        public int cacheLen = 0;

        public Model(LlmConfig cfg, ByteBuffer file, Map<String, TensorMeta> header) throws DcosLlm.LlmException {
            this.cfg = cfg;
            DetectedLayout detected = detectLayout(new HashSet<>(header.keySet()), cfg);
            WeightReader wr = new WeightReader(file, header);
            this.vocab = cfg.vocabSize;
            this.hidden = cfg.hidden;
            this.nLayer = cfg.nLayer;
            this.nHead = cfg.nHead;
            this.headDim = cfg.headDim;
            this.qDim = nHead * headDim;
            this.ropeInterleaved = cfg.ropeInterleaved;

            if (detected.layout == Layout.PETUH) {
                this.normStyle = NormStyle.LAYER;
                this.activation = Activation.GELU_EXACT;
                this.hasRope = false;
                this.learnedPos = true;
                this.gemmaNormOffset = false;
                this.embed = wr.loadDense("tok_emb.weight");
                this.posEmb = wr.loadDense("pos_emb.weight");
                this.finalNormW = wr.loadVector("ln_f.weight");
                this.finalNormB = null;
                this.lmHead = embed;
                this.lmHeadB = null;
                this.nKvHead = nHead;
                this.kvDim = qDim;
                this.embedScale = 1f;
                this.attnSoftcap = 0f;
                this.finalSoftcap = 0f;
                this.attnScale = 1f / (float) Math.sqrt(headDim);
                this.layers = loadPetuhLayers(wr);
            } else if (detected.layout == Layout.GPT2) {
                this.normStyle = NormStyle.LAYER;
                this.activation = Activation.GELU_TANH;
                this.hasRope = false;
                this.learnedPos = true;
                this.gemmaNormOffset = false;
                String root = detected.layerPrefix.substring(0, detected.layerPrefix.length() - "h.".length());
                this.embed = wr.loadDense(root + "wte.weight");
                this.posEmb = wr.has(root + "wpe.weight") ? wr.loadDense(root + "wpe.weight") : null;
                this.finalNormW = wr.loadVector(root + "ln_f.weight");
                this.finalNormB = wr.has(root + "ln_f.bias") ? wr.loadVector(root + "ln_f.bias") : null;
                this.lmHead = wr.has("lm_head.weight") ? wr.loadDense("lm_head.weight") : embed;
                this.lmHeadB = wr.has("lm_head.bias") ? wr.loadVector("lm_head.bias") : null;
                this.nKvHead = nHead;
                this.kvDim = qDim;
                this.embedScale = 1f;
                this.attnSoftcap = 0f;
                this.finalSoftcap = 0f;
                this.attnScale = 1f / (float) Math.sqrt(headDim);
                this.layers = loadGpt2Layers(wr, detected.layerPrefix);
            } else {
                String lp = detected.layerPrefix;
                this.gemmaNormOffset = cfg.gemmaNormOffset;
                this.activation = cfg.activation;
                this.hasRope = true;
                this.learnedPos = false;
                this.posEmb = null;
                this.embed = wr.loadDense(findEmbedName(wr));
                String finalNormName = findFinalNormName(wr, lp);
                this.finalNormW = wr.loadVector(finalNormName);
                String finalNormBias = finalNormName.endsWith(".weight")
                        ? finalNormName.substring(0, finalNormName.length() - ".weight".length()) + ".bias"
                        : finalNormName + ".bias";
                this.finalNormB = wr.has(finalNormBias) ? wr.loadVector(finalNormBias) : null;
                this.normStyle = this.finalNormB != null ? NormStyle.LAYER : (gemmaNormOffset ? NormStyle.RMS_GEMMA : NormStyle.RMS);
                this.lmHead = wr.has("lm_head.weight") ? wr.loadDense("lm_head.weight") : embed;
                this.lmHeadB = wr.has("lm_head.bias") ? wr.loadVector("lm_head.bias") : null;
                this.embedScale = cfg.embedScale;
                this.attnSoftcap = cfg.attnSoftcap;
                this.finalSoftcap = cfg.finalSoftcap;
                this.attnScale = cfg.queryPreAttnScalar > 0f
                        ? 1f / (float) Math.sqrt(cfg.queryPreAttnScalar)
                        : 1f / (float) Math.sqrt(headDim);
                this.layers = loadLlamaLikeLayers(wr, lp, cfg);
                int kvRows = layers[0].kW.rows();
                if (kvRows % headDim != 0) throw new DcosLlm.LlmException("invalid KV projection size");
                this.nKvHead = kvRows / headDim;
                this.kvDim = kvRows;
            }
            if (lyersCheck()) {
                // Validate attention head geometry.
                if (this.layers[0].qW.rows() != qDim) throw new DcosLlm.LlmException("q_proj output size does not match head count");
                if (this.nKvHead <= 0 || nHead % this.nKvHead != 0) throw new DcosLlm.LlmException("invalid GQA head ratio");
            }
            this.maxContext = chooseMaxContext(cfg.nPositions, nLayer, kvDim);
            this.kCache = new float[nLayer][maxContext * kvDim];
            this.vCache = new float[nLayer][maxContext * kvDim];
            int rotDim = headDim;
            if (cfg.partialRotary > 0f && cfg.partialRotary < 1f) {
                rotDim = Math.max(2, ((int) Math.floor(headDim * cfg.partialRotary)) & ~1);
            }
            this.rotaryHalf = rotDim / 2;
            this.invFreq = hasRope ? buildInvFreq(cfg, rotDim) : null;
            this.cosBuf = new float[rotaryHalf];
            this.sinBuf = new float[rotaryHalf];
            this.x = new float[hidden];
            this.norm = new float[hidden];
            this.q = new float[qDim];
            this.k = new float[kvDim];
            this.v = new float[kvDim];
            this.attn = new float[qDim];
            this.oProj = new float[hidden];
            int inter = Math.max(1, layers[0].upW == null ? cfg.intermediate : layers[0].upW.rows());
            this.mlpGate = new float[inter];
            this.mlpUp = new float[inter];
            this.mlpDown = new float[hidden];
            this.logits = new float[vocab];
            this.scores = new float[maxContext];
            this.probs = new float[vocab];
            this.sortedProbs = new float[vocab];
        }

        private static int chooseMaxContext(int modelPositions, int nLayer, int kvDim) {
            int max = Math.max(64, Math.min(modelPositions, MAX_LOCAL_CONTEXT));
            long bytesPerToken = (long) nLayer * kvDim * 2L * 4L; // K + V caches in float32
            long budget = 256L * 1024L * 1024L;
            if (bytesPerToken > 0 && bytesPerToken * max > budget) {
                int fit = (int) Math.max(512L, budget / bytesPerToken);
                max = Math.min(max, fit);
            }
            return Math.max(64, max);
        }

        private boolean lyersCheck() {
            return layers != null && layers.length > 0;
        }

        public int vocabSize() { return vocab; }
        public int maxContext() { return maxContext; }
        public void reset() { cacheLen = 0; }

        private static String findEmbedName(WeightReader wr) throws DcosLlm.LlmException {
            for (String n : new String[]{"model.embed_tokens.weight", "transformer.wte.weight", "model.embed_in.weight"}) {
                if (wr.has(n)) return n;
            }
            throw new DcosLlm.LlmException("could not find token embedding tensor");
        }

        private static String findFinalNormName(WeightReader wr, String lp) throws DcosLlm.LlmException {
            for (String n : new String[]{"model.norm.weight", "transformer.ln_f.weight", "gpt_neox.final_layer_norm.weight", "norm.weight", "ln_f.weight"}) {
                if (wr.has(n)) return n;
            }
            throw new DcosLlm.LlmException("could not find final norm tensor");
        }

        private Layer[] loadPetuhLayers(WeightReader wr) throws DcosLlm.LlmException {
            Layer[] out = new Layer[nLayer];
            for (int i = 0; i < nLayer; i++) {
                Layer l = new Layer();
                String base = "blocks." + i + ".";
                l.norm1W = wr.loadVector(base + "ln1.weight");
                l.norm2W = wr.loadVector(base + "ln2.weight");
                TensorMeta qkvM = wr.meta(base + "qkv.weight");
                if (qkvM.shape[0] != 3 * hidden) throw new DcosLlm.LlmException("unexpected qkv shape in " + base);
                l.qW = wr.loadQuant(base + "qkv.weight", 0, hidden);
                l.kW = wr.loadQuant(base + "qkv.weight", hidden, hidden);
                l.vW = wr.loadQuant(base + "qkv.weight", 2 * hidden, hidden);
                l.oW = wr.loadQuant(base + "proj.weight", 0, hidden);
                l.gateW = null;
                l.upW = wr.loadQuant(base + "fc.weight", 0, cfg.intermediate);
                l.downW = wr.loadQuant(base + "fc2.weight", 0, hidden);
                l.gated = false;
                out[i] = l;
            }
            return out;
        }

        private Layer[] loadGpt2Layers(WeightReader wr, String layerPrefix) throws DcosLlm.LlmException {
            Layer[] out = new Layer[nLayer];
            for (int i = 0; i < nLayer; i++) {
                Layer l = new Layer();
                String base = layerPrefix + i + ".";
                l.norm1W = wr.loadVector(base + "ln_1.weight");
                l.norm1B = wr.has(base + "ln_1.bias") ? wr.loadVector(base + "ln_1.bias") : null;
                l.norm2W = wr.loadVector(base + "ln_2.weight");
                l.norm2B = wr.has(base + "ln_2.bias") ? wr.loadVector(base + "ln_2.bias") : null;
                TensorMeta qkv = wr.meta(base + "attn.c_attn.weight");
                if (qkv.shape.length != 2 || qkv.shape[0] != hidden || qkv.shape[1] != 3 * hidden) {
                    throw new DcosLlm.LlmException("unexpected GPT2 c_attn shape");
                }
                // Conv1D weight is [in, out]; transpose to [out, in] then split q/k/v.
                QuantMatrix full = wr.loadQuantTransposed(base + "attn.c_attn.weight");
                l.qW = sliceRows(full, 0, hidden);
                l.kW = sliceRows(full, hidden, hidden);
                l.vW = sliceRows(full, 2 * hidden, hidden);
                if (wr.has(base + "attn.c_attn.bias")) {
                    float[] qkvB = wr.loadVector(base + "attn.c_attn.bias");
                    l.qB = Arrays.copyOfRange(qkvB, 0, hidden);
                    l.kB = Arrays.copyOfRange(qkvB, hidden, 2 * hidden);
                    l.vB = Arrays.copyOfRange(qkvB, 2 * hidden, 3 * hidden);
                }
                l.oW = wr.loadQuantTransposed(base + "attn.c_proj.weight");
                l.oB = wr.has(base + "attn.c_proj.bias") ? wr.loadVector(base + "attn.c_proj.bias") : null;
                TensorMeta fc = wr.meta(base + "mlp.c_fc.weight");
                if (fc.shape.length != 2 || fc.shape[0] != hidden) throw new DcosLlm.LlmException("unexpected GPT2 c_fc shape");
                l.upW = wr.loadQuantTransposed(base + "mlp.c_fc.weight");
                l.upB = wr.has(base + "mlp.c_fc.bias") ? wr.loadVector(base + "mlp.c_fc.bias") : null;
                l.downW = wr.loadQuantTransposed(base + "mlp.c_proj.weight");
                l.downB = wr.has(base + "mlp.c_proj.bias") ? wr.loadVector(base + "mlp.c_proj.bias") : null;
                l.gated = false;
                out[i] = l;
            }
            return out;
        }

        private static QuantMatrix sliceRows(QuantMatrix src, int rowStart, int rowCount) {
            int cols = src.cols;
            byte[] q = new byte[rowCount * cols];
            float[] scale = new float[rowCount];
            System.arraycopy(src.q, rowStart * cols, q, 0, rowCount * cols);
            System.arraycopy(src.scale, rowStart, scale, 0, rowCount);
            return new QuantMatrix(q, scale, rowCount, cols);
        }

        private Layer[] loadLlamaLikeLayers(WeightReader wr, String lp, LlmConfig cfg) throws DcosLlm.LlmException {
            Layer[] out = new Layer[nLayer];
            boolean fusedQkv = wr.has(lp + "0.self_attn.qkv_proj.weight");
            boolean fusedGateUp = wr.has(lp + "0.mlp.gate_up_proj.weight");
            for (int i = 0; i < nLayer; i++) {
                Layer l = new Layer();
                String base = lp + i + ".";
                l.norm1W = wr.loadVector(base + "input_layernorm.weight");
                l.norm1B = wr.has(base + "input_layernorm.bias") ? wr.loadVector(base + "input_layernorm.bias") : null;
                l.norm2W = wr.loadVector(base + "post_attention_layernorm.weight");
                l.norm2B = wr.has(base + "post_attention_layernorm.bias") ? wr.loadVector(base + "post_attention_layernorm.bias") : null;
                if (fusedQkv) {
                    TensorMeta qkv = wr.meta(base + "self_attn.qkv_proj.weight");
                    int kvDimCfg = Math.max(1, cfg.nKvHead) * headDim;
                    int expectedRows = qDim + 2 * kvDimCfg;
                    if (qkv.shape.length != 2 || qkv.shape[0] != expectedRows) {
                        throw new DcosLlm.LlmException("unexpected fused qkv shape in " + base);
                    }
                    l.qW = wr.loadQuant(base + "self_attn.qkv_proj.weight", 0, qDim);
                    l.kW = wr.loadQuant(base + "self_attn.qkv_proj.weight", qDim, kvDimCfg);
                    l.vW = wr.loadQuant(base + "self_attn.qkv_proj.weight", qDim + kvDimCfg, kvDimCfg);
                    if (wr.has(base + "self_attn.qkv_proj.bias")) {
                        float[] qkvB = wr.loadVector(base + "self_attn.qkv_proj.bias");
                        l.qB = Arrays.copyOfRange(qkvB, 0, qDim);
                        l.kB = Arrays.copyOfRange(qkvB, qDim, qDim + kvDimCfg);
                        l.vB = Arrays.copyOfRange(qkvB, qDim + kvDimCfg, qDim + 2 * kvDimCfg);
                    }
                } else {
                    l.qW = wr.loadQuant(base + "self_attn.q_proj.weight", 0, wr.meta(base + "self_attn.q_proj.weight").shape[0]);
                    l.kW = wr.loadQuant(base + "self_attn.k_proj.weight", 0, wr.meta(base + "self_attn.k_proj.weight").shape[0]);
                    l.vW = wr.loadQuant(base + "self_attn.v_proj.weight", 0, wr.meta(base + "self_attn.v_proj.weight").shape[0]);
                    l.qB = wr.has(base + "self_attn.q_proj.bias") ? wr.loadVector(base + "self_attn.q_proj.bias") : null;
                    l.kB = wr.has(base + "self_attn.k_proj.bias") ? wr.loadVector(base + "self_attn.k_proj.bias") : null;
                    l.vB = wr.has(base + "self_attn.v_proj.bias") ? wr.loadVector(base + "self_attn.v_proj.bias") : null;
                }
                l.oW = wr.loadQuant(base + "self_attn.o_proj.weight", 0, wr.meta(base + "self_attn.o_proj.weight").shape[0]);
                l.oB = wr.has(base + "self_attn.o_proj.bias") ? wr.loadVector(base + "self_attn.o_proj.bias") : null;
                l.qNormW = wr.has(base + "self_attn.q_norm.weight") ? wr.loadVector(base + "self_attn.q_norm.weight") : null;
                l.kNormW = wr.has(base + "self_attn.k_norm.weight") ? wr.loadVector(base + "self_attn.k_norm.weight") : null;

                if (fusedGateUp) {
                    TensorMeta gu = wr.meta(base + "mlp.gate_up_proj.weight");
                    if (gu.shape.length != 2 || gu.shape[0] % 2 != 0) throw new DcosLlm.LlmException("unexpected gate_up shape");
                    int inter = gu.shape[0] / 2;
                    l.gateW = wr.loadQuant(base + "mlp.gate_up_proj.weight", 0, inter);
                    l.upW = wr.loadQuant(base + "mlp.gate_up_proj.weight", inter, inter);
                    l.downW = wr.loadQuant(base + "mlp.down_proj.weight", 0, wr.meta(base + "mlp.down_proj.weight").shape[0]);
                    l.gated = true;
                } else if (wr.has(base + "mlp.gate_proj.weight")) {
                    l.gateW = wr.loadQuant(base + "mlp.gate_proj.weight", 0, wr.meta(base + "mlp.gate_proj.weight").shape[0]);
                    l.upW = wr.loadQuant(base + "mlp.up_proj.weight", 0, wr.meta(base + "mlp.up_proj.weight").shape[0]);
                    l.downW = wr.loadQuant(base + "mlp.down_proj.weight", 0, wr.meta(base + "mlp.down_proj.weight").shape[0]);
                    l.gated = true;
                } else if (wr.has(base + "mlp.fc1.weight")) {
                    l.upW = wr.loadQuant(base + "mlp.fc1.weight", 0, wr.meta(base + "mlp.fc1.weight").shape[0]);
                    l.downW = wr.loadQuant(base + "mlp.fc2.weight", 0, wr.meta(base + "mlp.fc2.weight").shape[0]);
                    l.gated = false;
                } else {
                    throw new DcosLlm.LlmException("unsupported MLP layout in " + base);
                }
                out[i] = l;
            }
            return out;
        }

        private static float[] buildInvFreq(LlmConfig cfg, int rotaryDim) {
            int half = rotaryDim / 2;
            float[] inv = new float[half];
            double theta = cfg.ropeTheta;
            for (int i = 0; i < half; i++) {
                inv[i] = (float) (1.0 / Math.pow(theta, (2.0 * i) / rotaryDim));
            }
            if (cfg.ropeScaling != null) {
                JsonObject rs = cfg.ropeScaling;
                String type = "";
                if (rs.has("rope_type") && rs.get("rope_type").isJsonPrimitive()) type = rs.get("rope_type").getAsString();
                else if (rs.has("type") && rs.get("type").isJsonPrimitive()) type = rs.get("type").getAsString();
                double factor = rs.has("factor") && rs.get("factor").isJsonPrimitive() ? rs.get("factor").getAsDouble() : 1.0;
                if (type.equalsIgnoreCase("linear") || type.equalsIgnoreCase("dynamic")) {
                    if (factor > 0) {
                        for (int i = 0; i < half; i++) inv[i] /= (float) factor;
                    }
                } else if (type.equalsIgnoreCase("llama3")) {
                    double lowF = rs.has("low_freq_factor") ? rs.get("low_freq_factor").getAsDouble() : 1.0;
                    double highF = rs.has("high_freq_factor") ? rs.get("high_freq_factor").getAsDouble() : 4.0;
                    double oldCtx = rs.has("original_max_position_embeddings")
                            ? rs.get("original_max_position_embeddings").getAsDouble() : 8192.0;
                    for (int i = 0; i < half; i++) {
                        double wavelen = 2.0 * Math.PI / inv[i];
                        double lowWavelen = oldCtx / lowF;
                        double highWavelen = oldCtx / highF;
                        if (wavelen > lowWavelen) {
                            inv[i] = (float) (inv[i] / factor);
                        } else if (wavelen >= highWavelen) {
                            double smooth = (oldCtx / wavelen - lowF) / (highF - lowF);
                            inv[i] = (float) ((1.0 - smooth) * inv[i] / factor + smooth * inv[i]);
                        }
                    }
                } else if (type.equalsIgnoreCase("yarn") || type.equalsIgnoreCase("longrope")) {
                    if (factor > 0) for (int i = 0; i < half; i++) inv[i] /= (float) factor;
                }
            }
            return inv;
        }

        private void computeRope(int pos) {
            if (!hasRope) return;
            for (int i = 0; i < rotaryHalf; i++) {
                double angle = pos * (double) invFreq[i];
                cosBuf[i] = (float) Math.cos(angle);
                sinBuf[i] = (float) Math.sin(angle);
            }
        }

        private void applyRope(float[] vec, int heads, int dim, int headDimActual) {
            int half = rotaryHalf;
            for (int h = 0; h < heads; h++) {
                int base = h * headDimActual;
                for (int i = 0; i < half; i++) {
                    float c = cosBuf[i];
                    float s = sinBuf[i];
                    if (ropeInterleaved) {
                        int i0 = base + 2 * i;
                        float x0 = vec[i0];
                        float x1 = vec[i0 + 1];
                        vec[i0] = x0 * c - x1 * s;
                        vec[i0 + 1] = x0 * s + x1 * c;
                    } else {
                        int i0 = base + i;
                        int i1 = base + i + half;
                        float x0 = vec[i0];
                        float x1 = vec[i1];
                        vec[i0] = x0 * c - x1 * s;
                        vec[i1] = x0 * s + x1 * c;
                    }
                }
            }
        }

        private void norm(float[] out, float[] in, float[] weight, float[] bias) {
            int n = hidden;
            if (normStyle == NormStyle.LAYER) {
                float mean = 0f;
                for (int i = 0; i < n; i++) mean += in[i];
                mean /= n;
                float var = 0f;
                for (int i = 0; i < n; i++) {
                    float d = in[i] - mean;
                    var += d * d;
                }
                var /= n;
                float inv = 1f / (float) Math.sqrt(var + cfg.normEps);
                if (bias != null) {
                    for (int i = 0; i < n; i++) out[i] = (in[i] - mean) * inv * weight[i] + bias[i];
                } else {
                    for (int i = 0; i < n; i++) out[i] = (in[i] - mean) * inv * weight[i];
                }
            } else {
                float sumSq = 0f;
                for (int i = 0; i < n; i++) sumSq += in[i] * in[i];
                float inv = 1f / (float) Math.sqrt(sumSq / n + cfg.normEps);
                if (normStyle == NormStyle.RMS_GEMMA) {
                    for (int i = 0; i < n; i++) out[i] = in[i] * inv * (weight[i] + 1f);
                } else {
                    for (int i = 0; i < n; i++) out[i] = in[i] * inv * weight[i];
                }
            }
        }

        private void rmsNormHead(float[] vec, int heads, int headDimActual, float[] weight) {
            for (int h = 0; h < heads; h++) {
                int base = h * headDimActual;
                float sumSq = 0f;
                for (int i = 0; i < headDimActual; i++) sumSq += vec[base + i] * vec[base + i];
                float inv = 1f / (float) Math.sqrt(sumSq / headDimActual + cfg.normEps);
                for (int i = 0; i < headDimActual; i++) vec[base + i] *= inv * weight[i];
            }
        }

        private static float applyActivation(Activation act, float x) {
            switch (act) {
                case SILU:
                    return x / (1f + (float) Math.exp(-x));
                case GELU_EXACT:
                    return 0.5f * x * (1f + erf(x * 0.70710678f));
                case GELU_TANH:
                default:
                    return 0.5f * x * (1f + (float) Math.tanh(0.7978845608f * (x + 0.044715f * x * x * x)));
            }
        }

        private static float erf(float x) {
            float sign = x < 0f ? -1f : 1f;
            float ax = Math.abs(x);
            float t = 1f / (1f + 0.3275911f * ax);
            float y = 1f - (((((1.061405429f * t - 1.453152027f) * t) + 1.421413741f) * t - 0.284496736f) * t + 0.254829592f) * t * (float) Math.exp(-ax * ax);
            return sign * y;
        }

        private static void addBias(float[] dst, float[] bias) {
            if (bias == null) return;
            for (int i = 0; i < dst.length; i++) dst[i] += bias[i];
        }

        public float[] forward(int tokenId) {
            if (tokenId < 0 || tokenId >= vocab) throw new IllegalArgumentException("token out of range");
            int pos = cacheLen;
            if (pos >= maxContext) throw new IllegalStateException("context window full");
            embed.row(tokenId, x);
            if (posEmb != null && pos < posEmb.rows()) {
                float[] p = new float[hidden];
                posEmb.row(pos, p);
                for (int i = 0; i < hidden; i++) x[i] += p[i];
            }
            if (embedScale != 1f) {
                for (int i = 0; i < hidden; i++) x[i] *= embedScale;
            }
            if (hasRope) computeRope(pos);
            for (int li = 0; li < nLayer; li++) {
                Layer l = layers[li];
                norm(norm, x, l.norm1W, l.norm1B);
                l.qW.matVec(q, norm);
                l.kW.matVec(k, norm);
                l.vW.matVec(v, norm);
                addBias(q, l.qB);
                addBias(k, l.kB);
                addBias(v, l.vB);
                if (l.qNormW != null) rmsNormHead(q, nHead, headDim, l.qNormW);
                if (l.kNormW != null) rmsNormHead(k, nKvHead, headDim, l.kNormW);
                if (hasRope) {
                    applyRope(q, nHead, qDim, headDim);
                    applyRope(k, nKvHead, kvDim, headDim);
                }
                float[] kc = kCache[li];
                float[] vc = vCache[li];
                System.arraycopy(k, 0, kc, pos * kvDim, kvDim);
                System.arraycopy(v, 0, vc, pos * kvDim, kvDim);
                int kvLen = pos + 1;
                Arrays.fill(attn, 0, qDim, 0f);
                int group = nHead / nKvHead;
                for (int h = 0; h < nHead; h++) {
                    int kvHead = h / group;
                    int qOff = h * headDim;
                    int kvOff = kvHead * headDim;
                    float maxScore = -Float.MAX_VALUE;
                    for (int j = 0; j < kvLen; j++) {
                        int kb = j * kvDim + kvOff;
                        float dot = 0f;
                        for (int d = 0; d < headDim; d++) dot += q[qOff + d] * kc[kb + d];
                        float s = dot * attnScale;
                        if (attnSoftcap > 0f) s = attnSoftcap * (float) Math.tanh(s / attnSoftcap);
                        scores[j] = s;
                        if (s > maxScore) maxScore = s;
                    }
                    float sum = 0f;
                    for (int j = 0; j < kvLen; j++) {
                        float e = (float) Math.exp(scores[j] - maxScore);
                        scores[j] = e;
                        sum += e;
                    }
                    float inv = 1f / sum;
                    for (int j = 0; j < kvLen; j++) {
                        float w = scores[j] * inv;
                        int vb = j * kvDim + kvOff;
                        for (int d = 0; d < headDim; d++) attn[qOff + d] += w * vc[vb + d];
                    }
                }
                l.oW.matVec(oProj, attn);
                addBias(oProj, l.oB);
                for (int i = 0; i < hidden; i++) x[i] += oProj[i];
                norm(norm, x, l.norm2W, l.norm2B);
                if (l.gated) {
                    if (l.gateW != null) {
                        l.gateW.matVec(mlpGate, norm);
                        addBias(mlpGate, l.gateB);
                    }
                    l.upW.matVec(mlpUp, norm);
                    addBias(mlpUp, l.upB);
                    if (l.gateW != null) {
                        for (int i = 0; i < mlpUp.length; i++) mlpUp[i] = applyActivation(activation, mlpGate[i]) * mlpUp[i];
                    } else {
                        for (int i = 0; i < mlpUp.length; i++) mlpUp[i] = applyActivation(activation, mlpUp[i]);
                    }
                } else {
                    l.upW.matVec(mlpUp, norm);
                    addBias(mlpUp, l.upB);
                    for (int i = 0; i < mlpUp.length; i++) mlpUp[i] = applyActivation(activation, mlpUp[i]);
                }
                l.downW.matVec(mlpDown, mlpUp);
                addBias(mlpDown, l.downB);
                for (int i = 0; i < hidden; i++) x[i] += mlpDown[i];
            }
            norm(norm, x, finalNormW, finalNormB);
            lmHead.matVec(logits, norm);
            addBias(logits, lmHeadB);
            if (finalSoftcap > 0f) {
                for (int i = 0; i < logits.length; i++) {
                    logits[i] = finalSoftcap * (float) Math.tanh(logits[i] / finalSoftcap);
                }
            }
            cacheLen = pos + 1;
            return logits;
        }

        public float[] probsBuffer() { return probs; }
        public float[] sortedProbsBuffer() { return sortedProbs; }
    }
}
