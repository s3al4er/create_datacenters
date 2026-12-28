package com.createdatacenters.client;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * DCOS LLM runtime ({@code dcllm}). Downloads a Hugging Face model into the per-device DCOS
 * filesystem, validates it against the configured maximum parameter budget, and runs actual local
 * inference for GPT / petuh-mythos style causal models in pure Java (byte-level BPE tokenizer,
 * KV-cached multi-head attention, sampling with temperature and nucleus/top-p).
 */
public final class DcosLlm {
    private DcosLlm() {}

    public static final String CACHE_ROOT = "/root/.cache/dcllm";
    private static final Pattern REPO_PATTERN = Pattern.compile("[A-Za-z0-9._-]+/[A-Za-z0-9._-]+");
    private static final int MAX_NEW_TOKENS = 160;
    private static final float TEMPERATURE = 0.7f;
    private static final float TOP_P = 0.9f;
    private static final int STOP_TOKEN = 2; // <|end|>

    public static final class LlmException extends Exception {
        public LlmException(String message) {
            super(message);
        }
    }

    public static String validateRepo(String repo) throws LlmException {
        if (repo == null || !REPO_PATTERN.matcher(repo).matches() || repo.contains("..")) {
            throw new LlmException("invalid model name '" + repo + "' (expected owner/model, e.g. RaspizdAI/petuh-mythos)");
        }
        return repo;
    }

    public static String modelDir(String repo) throws LlmException {
        return CACHE_ROOT + "/" + validateRepo(repo);
    }

    public static boolean isCached(DcosFs fs, String repo) {
        try {
            String dir = modelDir(repo);
            return fs.isFile(dir + "/config.json")
                    && fs.isFile(dir + "/tokenizer.json")
                    && fs.isBlob(dir + "/model.safetensors");
        } catch (LlmException e) {
            return false;
        }
    }

    public static List<String> listModels(DcosFs fs) {
        List<String> out = new ArrayList<>();
        if (!fs.isDir(CACHE_ROOT)) return out;
        for (String owner : fs.list(CACHE_ROOT)) {
            String ownerDir = CACHE_ROOT + "/" + owner;
            if (!fs.isDir(ownerDir)) continue;
            for (String name : fs.list(ownerDir)) {
                String modelDir = ownerDir + "/" + name;
                if (fs.isBlob(modelDir + "/model.safetensors")) {
                    long bytes = fs.size(modelDir);
                    out.add(owner + "/" + name + "  (" + humanMb(bytes) + ")");
                }
            }
        }
        return out;
    }

    public static void clean(DcosFs fs) {
        if (fs.exists(CACHE_ROOT)) fs.remove(CACHE_ROOT, true);
    }

    /** Downloads the model into the DCOS filesystem if it is not there yet and validates its size. */
    public static void ensureModel(DcosFs fs, String repo, double maxSizeB, Consumer<String> log) throws LlmException, InterruptedException {
        validateRepo(repo);
        String dir = modelDir(repo);
        String metaPath = dir + "/dcllm_meta.json";
        if (isCached(fs, repo)) {
            enforceCachedLimit(fs, repo, metaPath, maxSizeB);
            return;
        }
        log.accept("resolving " + repo + " on huggingface.co ...");
        String apiJson = httpGetString("https://huggingface.co/api/models/" + repo, 20);
        JsonObject api;
        try {
            api = JsonParser.parseString(apiJson).getAsJsonObject();
        } catch (Exception e) {
            throw new LlmException("could not parse Hugging Face metadata for " + repo);
        }
        if (api.has("error")) {
            throw new LlmException("model not found on Hugging Face: " + repo);
        }
        long params = extractParamCount(api);
        if (params <= 0) {
            throw new LlmException("could not determine model parameter count from Hugging Face metadata");
        }
        enforceLimit(repo, params, maxSizeB);
        log.accept("model: " + String.format(Locale.ROOT, "%.2fM", params / 1_000_000.0)
                + " params, limit " + (maxSizeB <= 0 ? "unlimited" : String.format(Locale.ROOT, "%.2fB", maxSizeB)));

        String configText = httpGetString("https://huggingface.co/" + repo + "/resolve/main/config.json", 30);
        JsonObject configJson;
        try {
            configJson = JsonParser.parseString(configText).getAsJsonObject();
        } catch (Exception e) {
            throw new LlmException("invalid config.json in " + repo);
        }
        String modelType = configJson.has("model_type") ? configJson.get("model_type").getAsString() : "";
        boolean petuh = "petuh".equalsIgnoreCase(modelType);
        if (configJson.has("architectures") && configJson.get("architectures").isJsonArray()) {
            for (JsonElement el : configJson.getAsJsonArray("architectures")) {
                if (el.isJsonPrimitive() && "PetuhMythos".equals(el.getAsString())) petuh = true;
            }
        }
        if (!petuh) {
            throw new LlmException("unsupported model architecture '" + modelType
                    + "' (dcllm currently runs petuh/GPT style models such as RaspizdAI/petuh-mythos)");
        }
        LlmConfig cfg;
        try {
            cfg = LlmConfig.fromJson(configJson);
        } catch (Exception e) {
            throw new LlmException("unsupported model config: " + e.getMessage());
        }
        String tokenizerText = httpGetString("https://huggingface.co/" + repo + "/resolve/main/tokenizer.json", 30);
        String modelingText = null;
        try {
            modelingText = httpGetString("https://huggingface.co/" + repo + "/resolve/main/modeling_petuh.py", 20);
        } catch (Exception ignored) {
        }

        log.accept("downloading model.safetensors (active weights only) ...");
        String weightsUrl = "https://huggingface.co/" + repo + "/resolve/main/model.safetensors";
        byte[] compact = downloadCompactSafetensors(weightsUrl, cfg, log);

        if (!fs.mkdir(dir, true) && !fs.isDir(dir)) {
            throw new LlmException("cannot create " + dir);
        }
        fs.write(dir + "/config.json", configText);
        fs.write(dir + "/tokenizer.json", tokenizerText);
        if (modelingText != null) fs.write(dir + "/modeling_petuh.py", modelingText);
        if (!fs.writeBlob(dir + "/model.safetensors", compact)) {
            throw new LlmException("cannot write model weights to " + dir + "/model.safetensors");
        }
        JsonObject meta = new JsonObject();
        meta.addProperty("repo", repo);
        meta.addProperty("architecture", "petuh");
        meta.addProperty("params", params);
        meta.addProperty("activeBytes", compact.length);
        if (api.has("usedStorage")) meta.addProperty("totalBytes", api.get("usedStorage").getAsLong());
        fs.write(metaPath, meta.toString());
        log.accept("saved model to " + dir + " (" + humanMb(compact.length) + " active weights)");
    }

    private static void enforceCachedLimit(DcosFs fs, String repo, String metaPath, double maxSizeB) throws LlmException {
        String metaText = fs.read(metaPath);
        if (metaText == null) return;
        try {
            JsonObject meta = JsonParser.parseString(metaText).getAsJsonObject();
            if (meta.has("params")) enforceLimit(repo, meta.get("params").getAsLong(), maxSizeB);
        } catch (Exception ignored) {
        }
    }

    private static void enforceLimit(String repo, long params, double maxSizeB) throws LlmException {
        if (maxSizeB > 0 && params > maxSizeB * 1_000_000_000.0) {
            throw new LlmException("model " + repo + " has " + formatParams(params)
                    + " parameters, exceeding maxModelSizeB=" + String.format(Locale.ROOT, "%.2fB", maxSizeB)
                    + " ([llm] in the server config)");
        }
    }

    private static String formatParams(long params) {
        if (params >= 1_000_000_000L) return String.format(Locale.ROOT, "%.2fB", params / 1_000_000_000.0);
        if (params >= 1_000_000L) return String.format(Locale.ROOT, "%.2fM", params / 1_000_000.0);
        return Long.toString(params);
    }

    private static String humanMb(long bytes) {
        if (bytes >= 1024L * 1024L) return String.format(Locale.ROOT, "%.1f MB", bytes / (1024.0 * 1024.0));
        return bytes + " B";
    }

    private static long extractParamCount(JsonObject api) {
        if (api.has("safetensors") && api.get("safetensors").isJsonObject()) {
            JsonObject st = api.getAsJsonObject("safetensors");
            if (st.has("total") && st.get("total").isJsonPrimitive()) {
                return st.get("total").getAsLong();
            }
            if (st.has("parameters") && st.get("parameters").isJsonObject()) {
                long sum = 0;
                for (Map.Entry<String, JsonElement> e : st.getAsJsonObject("parameters").entrySet()) {
                    if (e.getValue().isJsonPrimitive()) sum += e.getValue().getAsLong();
                }
                return sum;
            }
        }
        return -1;
    }

    private static HttpClient httpClient() {
        return HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(20))
                .followRedirects(HttpClient.Redirect.NORMAL)
                .build();
    }

    private static String httpGetString(String url, int timeoutSec) throws LlmException, InterruptedException {
        try {
            HttpClient client = httpClient();
            HttpRequest req = HttpRequest.newBuilder(URI.create(url))
                    .timeout(Duration.ofSeconds(timeoutSec))
                    .header("User-Agent", "DCOS-dcllm/1.0")
                    .header("Accept", "*/*")
                    .GET().build();
            HttpResponse<byte[]> resp = client.send(req, HttpResponse.BodyHandlers.ofByteArray());
            if (resp.statusCode() < 200 || resp.statusCode() >= 300) {
                throw new LlmException("HTTP " + resp.statusCode() + " while fetching " + url);
            }
            return new String(resp.body(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new LlmException("network error: " + e.getMessage());
        }
    }

    private static byte[] fetchRange(String url, long start, long end, int timeoutSec) throws LlmException, InterruptedException {
        long expected = end - start + 1;
        try {
            HttpClient client = httpClient();
            HttpRequest req = HttpRequest.newBuilder(URI.create(url))
                    .timeout(Duration.ofSeconds(timeoutSec))
                    .header("User-Agent", "DCOS-dcllm/1.0")
                    .header("Range", "bytes=" + start + "-" + end)
                    .GET().build();
            HttpResponse<InputStream> resp = client.send(req, HttpResponse.BodyHandlers.ofInputStream());
            int status = resp.statusCode();
            if (status != 206 && status != 200) {
                throw new LlmException("HTTP " + status + " while downloading model weights");
            }
            try (InputStream in = resp.body()) {
                if (status == 200 && start > 0) {
                    long toSkip = start;
                    while (toSkip > 0) {
                        long skipped = in.skip(toSkip);
                        if (skipped <= 0) {
                            if (in.read() < 0) break;
                            skipped = 1;
                        }
                        toSkip -= skipped;
                    }
                }
                ByteArrayOutputStream out = new ByteArrayOutputStream((int) Math.min(expected, Integer.MAX_VALUE));
                byte[] buf = new byte[64 * 1024];
                long remaining = expected;
                while (remaining > 0) {
                    int want = (int) Math.min(buf.length, remaining);
                    int r = in.read(buf, 0, want);
                    if (r < 0) break;
                    out.write(buf, 0, r);
                    remaining -= r;
                }
                if (remaining > 0) throw new LlmException("connection closed while downloading model weights");
                return out.toByteArray();
            }
        } catch (IOException e) {
            throw new LlmException("network error while downloading weights: " + e.getMessage());
        }
    }

    private static final class TensorInfo {
        final String name;
        final String dtype;
        final int[] shape;
        final long start;
        final long end;
        final long byteLength;
        TensorInfo(String name, String dtype, int[] shape, long start, long end) {
            this.name = name;
            this.dtype = dtype;
            this.shape = shape;
            this.start = start;
            this.end = end;
            long elems = 1;
            for (int s : shape) elems *= s;
            this.byteLength = "F32".equals(dtype) ? elems * 4 : elems * 2;
        }
    }

    private static Map<String, TensorInfo> readSafetensorsHeader(String url, Consumer<String> log) throws LlmException, InterruptedException {
        byte[] head = fetchRange(url, 0, 65535, 60);
        if (head.length < 8) throw new LlmException("invalid safetensors file");
        long headerLen = ByteBuffer.wrap(head, 0, 8).order(ByteOrder.LITTLE_ENDIAN).getLong();
        if (headerLen <= 0 || headerLen > 100_000_000L) throw new LlmException("invalid safetensors header length");
        byte[] headerBytes;
        if (8 + headerLen <= head.length) {
            headerBytes = Arrays.copyOfRange(head, 8, (int) (8 + headerLen));
        } else {
            byte[] all = fetchRange(url, 0, 8 + headerLen - 1, 60);
            headerBytes = Arrays.copyOfRange(all, 8, (int) (8 + headerLen));
        }
        JsonObject root;
        try {
            root = JsonParser.parseString(new String(headerBytes, StandardCharsets.UTF_8)).getAsJsonObject();
        } catch (Exception e) {
            throw new LlmException("invalid safetensors header");
        }
        // safetensors data_offsets are relative to the data section that starts right after the header.
        long dataBase = 8 + headerLen;
        Map<String, TensorInfo> out = new LinkedHashMap<>();
        for (Map.Entry<String, JsonElement> e : root.entrySet()) {
            String name = e.getKey();
            if (name.equals("__metadata__") || !e.getValue().isJsonObject()) continue;
            JsonObject obj = e.getValue().getAsJsonObject();
            String dtype = obj.has("dtype") ? obj.get("dtype").getAsString() : "";
            JsonArray shapeArr = obj.getAsJsonArray("shape");
            int[] shape = new int[shapeArr.size()];
            for (int i = 0; i < shape.length; i++) shape[i] = shapeArr.get(i).getAsInt();
            JsonArray offsets = obj.getAsJsonArray("data_offsets");
            long start = dataBase + offsets.get(0).getAsLong();
            long end = dataBase + offsets.get(1).getAsLong();
            out.put(name, new TensorInfo(name, dtype, shape, start, end));
        }
        return out;
    }

    private static byte[] downloadCompactSafetensors(String url, LlmConfig cfg, Consumer<String> log) throws LlmException, InterruptedException {
        Map<String, TensorInfo> all = readSafetensorsHeader(url, log);
        List<String> required = new ArrayList<>();
        required.add("tok_emb.weight");
        required.add("pos_emb.weight");
        required.add("ln_f.weight");
        for (int i = 0; i < cfg.nLayer; i++) {
            for (String suffix : new String[]{"ln1.weight", "ln2.weight", "qkv.weight", "proj.weight", "fc.weight", "fc2.weight"}) {
                required.add("blocks." + i + "." + suffix);
            }
        }
        List<TensorInfo> selected = new ArrayList<>();
        for (String name : required) {
            TensorInfo ti = all.get(name);
            if (ti == null) throw new LlmException("model is missing required tensor " + name);
            if (!"F32".equals(ti.dtype)) throw new LlmException("unsupported tensor dtype " + ti.dtype + " for " + name);
            if (ti.end - ti.start != ti.byteLength) throw new LlmException("invalid tensor size for " + name);
            selected.add(ti);
        }
        selected.sort(Comparator.comparingLong(t -> t.start));
        long dataSize = 0;
        JsonObject header = new JsonObject();
        JsonObject meta = new JsonObject();
        meta.addProperty("format", "pt");
        header.add("__metadata__", meta);
        for (TensorInfo ti : selected) {
            JsonObject obj = new JsonObject();
            obj.addProperty("dtype", ti.dtype);
            JsonArray shape = new JsonArray();
            for (int s : ti.shape) shape.add(s);
            obj.add("shape", shape);
            JsonArray off = new JsonArray();
            off.add(dataSize);
            long next = dataSize + ti.byteLength;
            off.add(next);
            obj.add("data_offsets", off);
            header.add(ti.name, obj);
            dataSize = next;
        }
        byte[] headerBytes = header.toString().getBytes(StandardCharsets.UTF_8);
        ByteArrayOutputStream out = new ByteArrayOutputStream((int) Math.min(8 + headerBytes.length + dataSize, Integer.MAX_VALUE));
        byte[] lenBytes = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(headerBytes.length).array();
        out.write(lenBytes, 0, lenBytes.length);
        out.write(headerBytes, 0, headerBytes.length);

        // Merge contiguous source ranges (skipping unused tensors such as the zeroed 'dead' weights).
        List<long[]> ranges = new ArrayList<>();
        for (TensorInfo ti : selected) {
            if (!ranges.isEmpty() && ranges.get(ranges.size() - 1)[1] == ti.start) {
                ranges.get(ranges.size() - 1)[1] = ti.end;
            } else {
                ranges.add(new long[]{ti.start, ti.end});
            }
        }
        long done = 0;
        for (long[] r : ranges) {
            byte[] chunk = fetchRange(url, r[0], r[1] - 1, 240);
            out.write(chunk, 0, chunk.length);
            done += chunk.length;
            log.accept("downloaded " + humanMb(done) + " / " + humanMb(dataSize));
        }
        if (done != dataSize) throw new LlmException("downloaded weight size mismatch");
        return out.toByteArray();
    }

    // --- model config -------------------------------------------------------------------------

    public static final class LlmConfig {
        final int vocabSize;
        final int nPositions;
        final int dModel;
        final int nLayer;
        final int nHead;
        final int nFf;

        private LlmConfig(int vocabSize, int nPositions, int dModel, int nLayer, int nHead, int nFf) {
            this.vocabSize = vocabSize;
            this.nPositions = nPositions;
            this.dModel = dModel;
            this.nLayer = nLayer;
            this.nHead = nHead;
            this.nFf = nFf;
        }

        static LlmConfig fromJson(JsonObject o) {
            int vocab = getInt(o, "vocab_size", 3456);
            int pos = getInt(o, "n_positions", getInt(o, "max_position_embeddings", 1024));
            int d = getInt(o, "d_model", getInt(o, "hidden_size", 512));
            int layers = getInt(o, "n_layer", getInt(o, "num_hidden_layers", 8));
            int heads = getInt(o, "n_head", getInt(o, "num_attention_heads", 8));
            int ff = getInt(o, "n_ff", getInt(o, "intermediate_size", 2048));
            if (vocab <= 0 || pos <= 0 || d <= 0 || layers <= 0 || heads <= 0 || ff <= 0 || d % heads != 0) {
                throw new IllegalArgumentException("invalid GPT dimensions");
            }
            return new LlmConfig(vocab, pos, d, layers, heads, ff);
        }

        private static int getInt(JsonObject o, String key, int def) {
            if (!o.has(key) || !o.get(key).isJsonPrimitive()) return def;
            return o.get(key).getAsInt();
        }
    }

    // --- byte-level BPE tokenizer -------------------------------------------------------------

    public static final class Tokenizer {
        private final Map<String, Integer> vocab = new HashMap<>();
        private final Map<Integer, String> idToToken = new HashMap<>();
        private final Map<Integer, String> added = new HashMap<>();
        private final Map<String, Integer> mergeRanks = new HashMap<>();
        private final String[] byteToChar = new String[256];
        private final Map<Character, Integer> charToByte = new HashMap<>();
        private final Pattern preToken = Pattern.compile(
                "'s|'t|'re|'ve|'m|'ll|'d| ?\\p{L}+| ?\\p{N}+| ?[^\\s\\p{L}\\p{N}]+|\\s+(?!\\S)|\\s+");

        private Tokenizer(String json) {
            buildByteMaps();
            JsonObject root = JsonParser.parseString(json).getAsJsonObject();
            JsonObject model = root.getAsJsonObject("model");
            JsonObject vocabObj = model.getAsJsonObject("vocab");
            int maxId = 0;
            for (Map.Entry<String, JsonElement> e : vocabObj.entrySet()) {
                int id = e.getValue().getAsInt();
                vocab.put(e.getKey(), id);
                idToToken.put(id, e.getKey());
                if (id > maxId) maxId = id;
            }
            if (root.has("added_tokens") && root.get("added_tokens").isJsonArray()) {
                for (JsonElement el : root.getAsJsonArray("added_tokens")) {
                    if (!el.isJsonObject()) continue;
                    JsonObject t = el.getAsJsonObject();
                    int id = t.get("id").getAsInt();
                    String content = t.get("content").getAsString();
                    added.put(id, content);
                    vocab.put(content, id);
                    idToToken.put(id, content);
                }
            }
            JsonArray merges = model.getAsJsonArray("merges");
            int rank = 0;
            for (JsonElement el : merges) {
                String a;
                String b;
                if (el.isJsonArray()) {
                    JsonArray pair = el.getAsJsonArray();
                    a = pair.get(0).getAsString();
                    b = pair.get(1).getAsString();
                } else {
                    String s = el.getAsString();
                    int sp = s.indexOf(' ');
                    if (sp < 0) continue;
                    a = s.substring(0, sp);
                    b = s.substring(sp + 1);
                }
                mergeRanks.putIfAbsent(a + "\u0000" + b, rank++);
            }
        }

        public static Tokenizer load(String json) {
            return new Tokenizer(json);
        }

        private void buildByteMaps() {
            List<Integer> bs = new ArrayList<>();
            for (int b = 33; b <= 126; b++) bs.add(b);
            for (int b = 161; b <= 172; b++) bs.add(b);
            for (int b = 174; b <= 255; b++) bs.add(b);
            List<Integer> cs = new ArrayList<>(bs);
            int n = 0;
            for (int b = 0; b < 256; b++) {
                if (!bs.contains(b)) {
                    bs.add(b);
                    cs.add(256 + n);
                    n++;
                }
            }
            for (int i = 0; i < bs.size(); i++) {
                char c = (char) (int) cs.get(i);
                byteToChar[bs.get(i)] = String.valueOf(c);
                charToByte.put(c, bs.get(i));
            }
        }

        /** Encodes plain text into BPE token ids (special tokens in user text are treated as literal text). */
        public int[] encode(String text) {
            if (text == null || text.isEmpty()) return new int[0];
            List<Integer> out = new ArrayList<>();
            Matcher m = preToken.matcher(text);
            while (m.find()) {
                String piece = m.group();
                byte[] bytes = piece.getBytes(StandardCharsets.UTF_8);
                List<String> tokens = new ArrayList<>(bytes.length);
                for (byte b : bytes) tokens.add(byteToChar[b & 0xFF]);
                bpe(tokens);
                for (String t : tokens) {
                    Integer id = vocab.get(t);
                    if (id != null) {
                        out.add(id);
                    } else {
                        for (int i = 0; i < t.length(); i++) {
                            String ch = String.valueOf(t.charAt(i));
                            Integer cid = vocab.get(ch);
                            if (cid != null) out.add(cid);
                        }
                    }
                }
            }
            int[] arr = new int[out.size()];
            for (int i = 0; i < arr.length; i++) arr[i] = out.get(i);
            return arr;
        }

        private void bpe(List<String> tokens) {
            while (tokens.size() > 1) {
                int bestRank = Integer.MAX_VALUE;
                int bestIdx = -1;
                for (int i = 0; i + 1 < tokens.size(); i++) {
                    Integer r = mergeRanks.get(tokens.get(i) + "\u0000" + tokens.get(i + 1));
                    if (r != null && r < bestRank) {
                        bestRank = r;
                        bestIdx = i;
                    }
                }
                if (bestIdx < 0) return;
                String a = tokens.get(bestIdx);
                String b = tokens.get(bestIdx + 1);
                for (int i = 0; i + 1 < tokens.size(); ) {
                    if (tokens.get(i).equals(a) && tokens.get(i + 1).equals(b)) {
                        tokens.set(i, a + b);
                        tokens.remove(i + 1);
                    } else {
                        i++;
                    }
                }
            }
        }

        public String decode(List<Integer> ids) {
            ByteArrayOutputStream buf = new ByteArrayOutputStream();
            StringBuilder out = new StringBuilder();
            for (int id : ids) {
                String special = added.get(id);
                if (special != null) {
                    flushBytes(buf, out);
                    out.append(special);
                    continue;
                }
                String tok = idToToken.get(id);
                if (tok == null) continue;
                for (int i = 0; i < tok.length(); i++) {
                    Integer b = charToByte.get(tok.charAt(i));
                    if (b != null) buf.write(b);
                }
            }
            flushBytes(buf, out);
            return out.toString();
        }

        private static void flushBytes(ByteArrayOutputStream buf, StringBuilder out) {
            if (buf.size() == 0) return;
            out.append(new String(buf.toByteArray(), StandardCharsets.UTF_8));
            buf.reset();
        }
    }

    // --- GPT / PetuhMythos inference engine ---------------------------------------------------

    public static final class ChatEngine {
        private final Tokenizer tokenizer;
        private final PetuhModel model;
        private final LlmConfig config;

        private ChatEngine(Tokenizer tokenizer, PetuhModel model, LlmConfig config) {
            this.tokenizer = tokenizer;
            this.model = model;
            this.config = config;
        }

        public int contextTokens() {
            return model.cacheLen;
        }

        public int maxContext() {
            return config.nPositions;
        }

        public int countTokens(String text) {
            return tokenizer.encode(text).length;
        }

        public void clearContext() {
            model.cacheLen = 0;
        }

        public String respond(String userText) throws InterruptedException, LlmException {
            int[] userTokens = tokenizer.encode(userText);
            int need = userTokens.length + 2 + 64;
            if (model.cacheLen + need > config.nPositions) {
                throw new LlmException("context window full (" + model.cacheLen + "/" + config.nPositions + ") - use /clear");
            }
            checkInterrupt();
            float[] logits = null;
            logits = model.forward(0); // <|user|>
            for (int tok : userTokens) {
                checkInterrupt();
                logits = model.forward(tok);
            }
            checkInterrupt();
            logits = model.forward(1); // <|assistant|>
            List<Integer> reply = new ArrayList<>();
            int maxNew = Math.min(MAX_NEW_TOKENS, config.nPositions - model.cacheLen - 1);
            for (int i = 0; i < maxNew; i++) {
                checkInterrupt();
                int next = sample(logits);
                if (next == STOP_TOKEN) {
                    model.forward(STOP_TOKEN); // keep <|end|> in the KV cache for the next turn
                    break;
                }
                reply.add(next);
                logits = model.forward(next);
            }
            if (reply.isEmpty()) return "";
            return tokenizer.decode(reply);
        }

        private void checkInterrupt() throws InterruptedException {
            if (Thread.currentThread().isInterrupted()) throw new InterruptedException();
        }

        private int sample(float[] logits) {
            int n = logits.length;
            float max = -Float.MAX_VALUE;
            for (int i = 0; i < n; i++) {
                float v = logits[i] / TEMPERATURE;
                if (v > max) max = v;
            }
            float sum = 0f;
            for (int i = 0; i < n; i++) {
                float p = (float) Math.exp(logits[i] / TEMPERATURE - max);
                model.probs[i] = p;
                sum += p;
            }
            for (int i = 0; i < n; i++) model.probs[i] /= sum;
            System.arraycopy(model.probs, 0, model.sortedProbs, 0, n);
            Arrays.sort(model.sortedProbs, 0, n);
            float cumulative = 0f;
            float cutoff = 0f;
            for (int i = n - 1; i >= 0; i--) {
                cumulative += model.sortedProbs[i];
                cutoff = model.sortedProbs[i];
                if (cumulative >= TOP_P) break;
            }
            float total = 0f;
            for (int i = 0; i < n; i++) if (model.probs[i] >= cutoff) total += model.probs[i];
            double r = model.random.nextDouble() * total;
            int fallback = 0;
            for (int i = 0; i < n; i++) {
                float p = model.probs[i];
                if (p < cutoff) continue;
                fallback = i;
                r -= p;
                if (r <= 0.0) return i;
            }
            return fallback;
        }
    }

    public static ChatEngine loadChat(DcosFs fs, String repo) throws LlmException {
        String dir = modelDir(repo);
        String configText = fs.read(dir + "/config.json");
        String tokenizerText = fs.read(dir + "/tokenizer.json");
        byte[] weights = fs.readBlob(dir + "/model.safetensors");
        if (configText == null || tokenizerText == null || weights == null) {
            throw new LlmException("model files are missing for " + repo + " (run 'dcllm clean' and download again)");
        }
        try {
            LlmConfig cfg = LlmConfig.fromJson(JsonParser.parseString(configText).getAsJsonObject());
            Tokenizer tokenizer = Tokenizer.load(tokenizerText);
            PetuhModel model = new PetuhModel(cfg, weights);
            return new ChatEngine(tokenizer, model, cfg);
        } catch (LlmException e) {
            throw e;
        } catch (Exception e) {
            throw new LlmException("failed to load model: " + e.getMessage());
        }
    }

    private static final class PetuhModel {
        final LlmConfig config;
        final float[] tokEmb;
        final float[] posEmb;
        final float[] lnF;
        final float[][] ln1;
        final float[][] ln2;
        final float[][] qkv;
        final float[][] proj;
        final float[][] fc;
        final float[][] fc2;
        final float[][] kCache;
        final float[][] vCache;
        final float[] x;
        final float[] norm;
        final float[] qkvTmp;
        final float[] attn;
        final float[] projTmp;
        final float[] ff;
        final float[] fc2Tmp;
        final float[] logits;
        final float[] scores;
        final float[] probs;
        final float[] sortedProbs;
        final Random random = new Random();
        int cacheLen = 0;

        PetuhModel(LlmConfig cfg, byte[] data) throws LlmException {
            this.config = cfg;
            if (data.length < 8) throw new LlmException("invalid model file");
            long headerLen = ByteBuffer.wrap(data, 0, 8).order(ByteOrder.LITTLE_ENDIAN).getLong();
            if (headerLen <= 0 || 8 + headerLen > data.length) throw new LlmException("invalid model header");
            int dataStart = (int) (8 + headerLen);
            JsonObject header;
            try {
                header = JsonParser.parseString(new String(data, 8, (int) headerLen, StandardCharsets.UTF_8)).getAsJsonObject();
            } catch (Exception e) {
                throw new LlmException("invalid model header JSON");
            }
            int d = cfg.dModel;
            int vocab = cfg.vocabSize;
            tokEmb = loadTensor(data, dataStart, header, "tok_emb.weight", vocab * d);
            posEmb = loadTensor(data, dataStart, header, "pos_emb.weight", cfg.nPositions * d);
            lnF = loadTensor(data, dataStart, header, "ln_f.weight", d);
            ln1 = new float[cfg.nLayer][];
            ln2 = new float[cfg.nLayer][];
            qkv = new float[cfg.nLayer][];
            proj = new float[cfg.nLayer][];
            fc = new float[cfg.nLayer][];
            fc2 = new float[cfg.nLayer][];
            for (int i = 0; i < cfg.nLayer; i++) {
                ln1[i] = loadTensor(data, dataStart, header, "blocks." + i + ".ln1.weight", d);
                ln2[i] = loadTensor(data, dataStart, header, "blocks." + i + ".ln2.weight", d);
                qkv[i] = loadTensor(data, dataStart, header, "blocks." + i + ".qkv.weight", 3 * d * d);
                proj[i] = loadTensor(data, dataStart, header, "blocks." + i + ".proj.weight", d * d);
                fc[i] = loadTensor(data, dataStart, header, "blocks." + i + ".fc.weight", cfg.nFf * d);
                fc2[i] = loadTensor(data, dataStart, header, "blocks." + i + ".fc2.weight", d * cfg.nFf);
            }
            kCache = new float[cfg.nLayer][cfg.nPositions * d];
            vCache = new float[cfg.nLayer][cfg.nPositions * d];
            x = new float[d];
            norm = new float[d];
            qkvTmp = new float[3 * d];
            attn = new float[d];
            projTmp = new float[d];
            ff = new float[cfg.nFf];
            fc2Tmp = new float[d];
            logits = new float[vocab];
            scores = new float[cfg.nPositions];
            probs = new float[vocab];
            sortedProbs = new float[vocab];
        }

        private static float[] loadTensor(byte[] data, int dataStart, JsonObject header, String name, int expectedFloats) throws LlmException {
            if (!header.has(name)) throw new LlmException("model is missing tensor " + name);
            JsonObject obj = header.getAsJsonObject(name);
            JsonArray offsets = obj.getAsJsonArray("data_offsets");
            long start = offsets.get(0).getAsLong();
            long end = offsets.get(1).getAsLong();
            int byteLen = expectedFloats * 4;
            if (end - start != byteLen) throw new LlmException("tensor " + name + " has unexpected size");
            if (dataStart + end > data.length) throw new LlmException("model tensor " + name + " is out of range");
            float[] arr = new float[expectedFloats];
            ByteBuffer.wrap(data, dataStart + (int) start, byteLen).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer().get(arr);
            return arr;
        }

        float[] forward(int tokenId) {
            if (tokenId < 0 || tokenId >= config.vocabSize) throw new IllegalArgumentException("token out of range");
            int pos = cacheLen;
            if (pos >= config.nPositions) throw new IllegalStateException("context window full");
            int d = config.dModel;
            int tokBase = tokenId * d;
            int posBase = pos * d;
            for (int i = 0; i < d; i++) x[i] = tokEmb[tokBase + i] + posEmb[posBase + i];
            int kvLen = pos + 1;
            int nHead = config.nHead;
            int headDim = d / nHead;
            float scale = 1f / (float) Math.sqrt(headDim);
            for (int layer = 0; layer < config.nLayer; layer++) {
                layerNorm(norm, x, ln1[layer], d);
                matVec(qkvTmp, qkv[layer], norm, 3 * d, d);
                float[] kc = kCache[layer];
                float[] vc = vCache[layer];
                System.arraycopy(qkvTmp, d, kc, pos * d, d);
                System.arraycopy(qkvTmp, 2 * d, vc, pos * d, d);
                Arrays.fill(attn, 0, d, 0f);
                for (int h = 0; h < nHead; h++) {
                    int hOff = h * headDim;
                    float maxScore = -Float.MAX_VALUE;
                    for (int j = 0; j < kvLen; j++) {
                        int kb = j * d + hOff;
                        float dot = 0f;
                        for (int k = 0; k < headDim; k++) dot += qkvTmp[hOff + k] * kc[kb + k];
                        float s = dot * scale;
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
                        int vb = j * d + hOff;
                        for (int k = 0; k < headDim; k++) attn[hOff + k] += w * vc[vb + k];
                    }
                }
                matVec(projTmp, proj[layer], attn, d, d);
                for (int i = 0; i < d; i++) x[i] += projTmp[i];
                layerNorm(norm, x, ln2[layer], d);
                matVec(ff, fc[layer], norm, config.nFf, d);
                for (int i = 0; i < config.nFf; i++) ff[i] = gelu(ff[i]);
                matVec(fc2Tmp, fc2[layer], ff, d, config.nFf);
                for (int i = 0; i < d; i++) x[i] += fc2Tmp[i];
            }
            layerNorm(norm, x, lnF, d);
            matVec(logits, tokEmb, norm, config.vocabSize, d);
            cacheLen = pos + 1;
            return logits;
        }

        private static void layerNorm(float[] out, float[] in, float[] weight, int n) {
            float mean = 0f;
            for (int i = 0; i < n; i++) mean += in[i];
            mean /= n;
            float var = 0f;
            for (int i = 0; i < n; i++) {
                float v = in[i] - mean;
                var += v * v;
            }
            var /= n;
            float inv = 1f / (float) Math.sqrt(var + 1e-5f);
            for (int i = 0; i < n; i++) out[i] = (in[i] - mean) * inv * weight[i];
        }

        private static void matVec(float[] out, float[] w, float[] x, int outDim, int inDim) {
            for (int o = 0; o < outDim; o++) {
                int base = o * inDim;
                float s = 0f;
                int i = 0;
                for (; i + 3 < inDim; i += 4) {
                    s += w[base + i] * x[i]
                            + w[base + i + 1] * x[i + 1]
                            + w[base + i + 2] * x[i + 2]
                            + w[base + i + 3] * x[i + 3];
                }
                for (; i < inDim; i++) s += w[base + i] * x[i];
                out[o] = s;
            }
        }

        private static float gelu(float x) {
            return 0.5f * x * (1f + erf(x * 0.70710678f));
        }

        private static float erf(float x) {
            float sign = x < 0f ? -1f : 1f;
            float ax = Math.abs(x);
            float t = 1f / (1f + 0.3275911f * ax);
            float y = 1f - (((((1.061405429f * t - 1.453152027f) * t) + 1.421413741f) * t - 0.284496736f) * t + 0.254829592f) * t * (float) Math.exp(-ax * ax);
            return sign * y;
        }
    }
}
