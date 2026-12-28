package com.createdatacenters.client;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.MappedByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.function.Consumer;
import java.util.regex.Pattern;

/**
 * DCOS LLM runtime ({@code dcllm}). Downloads a Hugging Face *ForCausalLM model into the
 * per-device DCOS filesystem (weights as a binary blob, tokenizer/config as text files), validates
 * its parameter count against {@code [llm] maxModelSizeB}, and runs real local inference using
 * {@link DcosLlmModel} + {@link DcosLlmTokenizer}.
 */
public final class DcosLlm {
    private DcosLlm() {}

    public static final String CACHE_ROOT = "/root/.cache/dcllm";
    private static final Pattern REPO_PATTERN = Pattern.compile("[A-Za-z0-9._-]+/[A-Za-z0-9._-]+");
    private static final int MAX_NEW_TOKENS = 160;
    private static final float TEMPERATURE = 0.7f;
    private static final float TOP_P = 0.9f;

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
                    String arch = "";
                    String metaText = fs.read(modelDir + "/dcllm_meta.json");
                    if (metaText != null) {
                        try {
                            JsonObject m = JsonParser.parseString(metaText).getAsJsonObject();
                            if (m.has("architecture")) arch = " [" + m.get("architecture").getAsString() + "]";
                            if (m.has("modelType") && !m.get("modelType").getAsString().isEmpty()) {
                                arch = " [" + m.get("modelType").getAsString() + "]";
                            }
                        } catch (Exception ignored) {
                        }
                    }
                    out.add(owner + "/" + name + arch + "  (" + humanBytes(bytes) + ")");
                }
            }
        }
        return out;
    }

    public static void clean(DcosFs fs) {
        if (fs.exists(CACHE_ROOT)) fs.remove(CACHE_ROOT, true);
    }

    private static final class SelectedTensor {
        final DcosLlmModel.TensorMeta meta;
        final int fileIndex;
        final String url;
        SelectedTensor(DcosLlmModel.TensorMeta meta, int fileIndex, String url) {
            this.meta = meta;
            this.fileIndex = fileIndex;
            this.url = url;
        }
    }

    /** Downloads the model into the DCOS filesystem if needed and validates its size and layout. */
    public static void ensureModel(DcosFs fs, String repo, double maxSizeB, Consumer<String> log) throws LlmException, InterruptedException {
        ensureModel(fs, repo, maxSizeB, -1, log);
    }

    /** Same as {@link #ensureModel(DcosFs, String, double, Consumer)}, throttling downloads to limitMbps (>0). */
    public static void ensureModel(DcosFs fs, String repo, double maxSizeB, int limitMbps, Consumer<String> log) throws LlmException, InterruptedException {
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
        if (api.has("error")) throw new LlmException("model not found on Hugging Face: " + repo);
        long params = extractParamCount(api);
        if (params <= 0) throw new LlmException("could not determine model parameter count from Hugging Face metadata");
        enforceLimit(repo, params, maxSizeB);
        log.accept("model: " + formatParams(params) + " params, limit "
                + (maxSizeB <= 0 ? "unlimited" : String.format(Locale.ROOT, "%.2fB", maxSizeB)));

        String baseUrl = "https://huggingface.co/" + repo + "/resolve/main/";
        String configText = httpGetString(baseUrl + "config.json", 30);
        JsonObject configJson;
        DcosLlmModel.LlmConfig cfg;
        try {
            configJson = JsonParser.parseString(configText).getAsJsonObject();
            cfg = DcosLlmModel.LlmConfig.fromJson(configJson);
        } catch (Exception e) {
            throw new LlmException("unsupported config.json: " + e.getMessage());
        }
        String tokenizerText;
        try {
            tokenizerText = httpGetString(baseUrl + "tokenizer.json", 60);
        } catch (LlmException e) {
            throw new LlmException("tokenizer.json is required (Hugging Face fast tokenizer): " + e.getMessage());
        }
        String tokenizerConfigText = null;
        try {
            tokenizerConfigText = httpGetString(baseUrl + "tokenizer_config.json", 20);
        } catch (LlmException ignored) {
        }
        String generationConfigText = null;
        try {
            generationConfigText = httpGetString(baseUrl + "generation_config.json", 20);
        } catch (LlmException ignored) {
        }

        // Validate tokenizer + chat template before downloading weights.
        DcosLlmTokenizer tokenizer;
        try {
            tokenizer = DcosLlmTokenizer.load(tokenizerText);
            DcosLlmTokenizer.ChatTemplate.create(tokenizer, tokenizerConfigText, configJson);
        } catch (Exception e) {
            throw new LlmException("unsupported tokenizer/chat template: " + e.getMessage());
        }

        // Locate safetensors files (single file or sharded).
        List<String> weightFiles = new ArrayList<>();
        if (api.has("siblings") && api.get("siblings").isJsonArray()) {
            for (JsonElement el : api.getAsJsonArray("siblings")) {
                if (!el.isJsonObject()) continue;
                JsonObject o = el.getAsJsonObject();
                if (!o.has("rfilename") || !o.get("rfilename").isJsonPrimitive()) continue;
                String f = o.get("rfilename").getAsString();
                if (f.endsWith(".safetensors")) weightFiles.add(f);
            }
        }
        if (weightFiles.contains("model.safetensors")) {
            weightFiles = List.of("model.safetensors");
        } else {
            List<String> shards = new ArrayList<>();
            for (String f : weightFiles) {
                if (f.matches("model-\\d+-of-\\d+\\.safetensors") || !f.contains("/")) shards.add(f);
            }
            shards.sort(Comparator.naturalOrder());
            weightFiles = shards;
        }
        if (weightFiles.isEmpty()) {
            throw new LlmException("no .safetensors weight file found in this repository (only safetensors models are supported)");
        }

        // Fetch safetensors headers and select inference tensors.
        List<SelectedTensor> tensors = new ArrayList<>();
        int fileIndex = 0;
        for (String file : weightFiles) {
            String url = baseUrl + file;
            Map<String, DcosLlmModel.TensorMeta> header = fetchSafetensorsHeader(url);
            for (DcosLlmModel.TensorMeta meta : header.values()) {
                if (isExcludedTensor(meta.name)) continue;
                if (DcosLlmModel.dtypeBytes(meta.dtype) == 0) {
                    throw new LlmException("unsupported tensor dtype " + meta.dtype + " (" + meta.name + ")");
                }
                tensors.add(new SelectedTensor(meta, fileIndex, url));
            }
            fileIndex++;
        }
        if (tensors.isEmpty()) throw new LlmException("no tensors found in safetensors files");
        // Verify the architecture/naming layout is supported before downloading gigabytes of weights.
        java.util.Set<String> names = new java.util.HashSet<>();
        for (SelectedTensor t : tensors) names.add(t.meta.name);
        DcosLlmModel.detectLayout(names, cfg);
        log.accept("architecture: " + (cfg.modelType.isEmpty() ? "unknown" : cfg.modelType)
                + (cfg.architecture.isEmpty() ? "" : " (" + cfg.architecture + ")")
                + ", " + tensors.size() + " tensors in " + weightFiles.size() + " file(s)");

        // Build compact safetensors (all selected tensors, preserving dtype/shape).
        tensors.sort(Comparator.<SelectedTensor>comparingInt(t -> t.fileIndex).thenComparingLong(t -> t.meta.start));
        long dataSize = 0;
        JsonObject newHeader = new JsonObject();
        JsonObject fileMeta = new JsonObject();
        fileMeta.addProperty("format", "pt");
        newHeader.add("__metadata__", fileMeta);
        for (SelectedTensor t : tensors) {
            DcosLlmModel.TensorMeta m = t.meta;
            JsonObject obj = new JsonObject();
            obj.addProperty("dtype", m.dtype);
            JsonArray shape = new JsonArray();
            for (int s : m.shape) shape.add(s);
            obj.add("shape", shape);
            JsonArray off = new JsonArray();
            off.add(dataSize);
            long next = dataSize + m.byteLength;
            off.add(next);
            obj.add("data_offsets", off);
            newHeader.add(m.name, obj);
            dataSize = next;
        }
        byte[] headerBytes = newHeader.toString().getBytes(StandardCharsets.UTF_8);
        ByteArrayOutputStream out = new ByteArrayOutputStream((int) Math.min(8 + headerBytes.length + dataSize, Integer.MAX_VALUE));
        byte[] lenBytes = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(headerBytes.length).array();
        out.write(lenBytes, 0, lenBytes.length);
        out.write(headerBytes, 0, headerBytes.length);

        log.accept("downloading active weights (" + humanBytes(dataSize) + ") ...");
        long done = 0;
        int i = 0;
        while (i < tensors.size()) {
            int fi = tensors.get(i).fileIndex;
            String url = tensors.get(i).url;
            List<long[]> ranges = new ArrayList<>();
            while (i < tensors.size() && tensors.get(i).fileIndex == fi) {
                SelectedTensor t = tensors.get(i++);
                if (!ranges.isEmpty() && ranges.get(ranges.size() - 1)[1] == t.meta.start) {
                    ranges.get(ranges.size() - 1)[1] = t.meta.end;
                } else {
                    ranges.add(new long[]{t.meta.start, t.meta.end});
                }
            }
            for (long[] r : ranges) {
                byte[] chunk = fetchRange(url, r[0], r[1] - 1, 600);
                out.write(chunk, 0, chunk.length);
                done += chunk.length;
                log.accept("downloaded " + humanBytes(done) + " / " + humanBytes(dataSize));
                if (limitMbps > 0 && chunk.length > 0) {
                    long sleepMs = chunk.length * 8L * 1000L / (limitMbps * 1_000_000L);
                    if (sleepMs > 0) Thread.sleep(sleepMs);
                }
            }
        }
        if (done != dataSize) throw new LlmException("downloaded weight size mismatch");

        if (!fs.mkdir(dir, true) && !fs.isDir(dir)) throw new LlmException("cannot create " + dir);
        fs.write(dir + "/config.json", configText);
        fs.write(dir + "/tokenizer.json", tokenizerText);
        if (tokenizerConfigText != null) fs.write(dir + "/tokenizer_config.json", tokenizerConfigText);
        if (generationConfigText != null) fs.write(dir + "/generation_config.json", generationConfigText);
        if ("petuh".equalsIgnoreCase(cfg.modelType)) {
            try {
                fs.write(dir + "/modeling_petuh.py", httpGetString(baseUrl + "modeling_petuh.py", 20));
            } catch (Exception ignored) {
            }
        }
        if (!fs.writeBlob(dir + "/model.safetensors", out.toByteArray())) {
            throw new LlmException("cannot write model weights to " + dir + "/model.safetensors");
        }
        JsonObject meta = new JsonObject();
        meta.addProperty("repo", repo);
        meta.addProperty("modelType", cfg.modelType);
        meta.addProperty("architecture", cfg.architecture);
        meta.addProperty("params", params);
        meta.addProperty("activeBytes", dataSize);
        if (api.has("usedStorage") && api.get("usedStorage").isJsonPrimitive()) {
            meta.addProperty("totalBytes", api.get("usedStorage").getAsLong());
        }
        fs.write(metaPath, meta.toString());
        log.accept("saved model to " + dir + " (" + humanBytes(dataSize) + " active weights)");
    }

    private static boolean isExcludedTensor(String name) {
        if (name.equals("dead")) return true;
        if (name.contains("rotary_emb")) return true;
        if (name.endsWith("inv_freq")) return true;
        if (name.contains("cos_cached") || name.contains("sin_cached")) return true;
        if (name.endsWith(".attn.bias") || name.endsWith(".attn.masked_bias")) return true;
        return false;
    }

    private static Map<String, DcosLlmModel.TensorMeta> fetchSafetensorsHeader(String url) throws LlmException, InterruptedException {
        byte[] head = fetchRange(url, 0, 65535, 60);
        long headerLen = ByteBuffer.wrap(head, 0, 8).order(ByteOrder.LITTLE_ENDIAN).getLong();
        if (headerLen <= 0 || headerLen > 100_000_000L) throw new LlmException("invalid safetensors header in " + url);
        if (8 + headerLen > head.length) {
            head = fetchRange(url, 0, 8 + headerLen - 1, 60);
        }
        return DcosLlmModel.parseHeader(head);
    }

    private static void enforceCachedLimit(DcosFs fs, String repo, String metaPath, double maxSizeB) throws LlmException {
        String metaText = fs.read(metaPath);
        if (metaText == null) return;
        try {
            JsonObject meta = JsonParser.parseString(metaText).getAsJsonObject();
            if (meta.has("params") && meta.get("params").isJsonPrimitive()) {
                enforceLimit(repo, meta.get("params").getAsLong(), maxSizeB);
            }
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

    private static String humanBytes(long bytes) {
        if (bytes >= 1024L * 1024L * 1024L) return String.format(Locale.ROOT, "%.2f GB", bytes / (1024.0 * 1024.0 * 1024.0));
        if (bytes >= 1024L * 1024L) return String.format(Locale.ROOT, "%.1f MB", bytes / (1024.0 * 1024.0));
        return bytes + " B";
    }

    private static long extractParamCount(JsonObject api) {
        if (api.has("safetensors") && api.get("safetensors").isJsonObject()) {
            JsonObject st = api.getAsJsonObject("safetensors");
            if (st.has("total") && st.get("total").isJsonPrimitive()) return st.get("total").getAsLong();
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
        if (expected <= 0) return new byte[0];
        try {
            HttpClient client = httpClient();
            HttpRequest req = HttpRequest.newBuilder(URI.create(url))
                    .timeout(Duration.ofSeconds(timeoutSec))
                    .header("User-Agent", "DCOS-dcllm/1.0")
                    .header("Range", "bytes=" + start + "-" + end)
                    .GET().build();
            HttpResponse<InputStream> resp = client.send(req, HttpResponse.BodyHandlers.ofInputStream());
            int status = resp.statusCode();
            if (status != 206 && status != 200) throw new LlmException("HTTP " + status + " while downloading model weights");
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
                byte[] out = new byte[(int) Math.min(expected, Integer.MAX_VALUE)];
                int filled = 0;
                while (filled < out.length) {
                    int r = in.read(out, filled, out.length - filled);
                    if (r < 0) break;
                    filled += r;
                }
                if (filled != out.length) throw new LlmException("connection closed while downloading model weights");
                return out;
            }
        } catch (IOException e) {
            throw new LlmException("network error while downloading weights: " + e.getMessage());
        }
    }

    // --- chat engine --------------------------------------------------------------------------

    public static final class ChatEngine {
        private final DcosLlmTokenizer tokenizer;
        private final DcosLlmTokenizer.ChatTemplate template;
        private final DcosLlmModel.Model model;
        private final Random random = new Random();

        private ChatEngine(DcosLlmTokenizer tokenizer, DcosLlmTokenizer.ChatTemplate template, DcosLlmModel.Model model) {
            this.tokenizer = tokenizer;
            this.template = template;
            this.model = model;
        }

        public int contextTokens() { return model.cacheLen; }
        public int maxContext() { return model.maxContext(); }

        public int countTokens(String text) {
            return tokenizer.encode(text).length;
        }

        public void clearContext() {
            model.reset();
        }

        public String respond(String userText) throws InterruptedException, LlmException {
            boolean first = model.cacheLen == 0;
            int[] turn = template.formatTurn(userText, first);
            if (model.cacheLen + turn.length + 16 > model.maxContext()) {
                throw new LlmException("context window full (" + model.cacheLen + "/" + model.maxContext() + ") - use /clear");
            }
            checkInterrupt();
            float[] logits = null;
            for (int tok : turn) {
                checkInterrupt();
                if (tok < 0 || tok >= model.vocabSize()) continue;
                logits = model.forward(tok);
            }
            if (logits == null) return "";
            List<Integer> reply = new ArrayList<>();
            int maxNew = Math.min(MAX_NEW_TOKENS, model.maxContext() - model.cacheLen - 1);
            for (int i = 0; i < maxNew; i++) {
                checkInterrupt();
                int next = sample(logits);
                if (template.isStop(next)) {
                    if (next >= 0 && next < model.vocabSize()) model.forward(next);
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
            float[] probs = model.probsBuffer();
            float[] sorted = model.sortedProbsBuffer();
            float max = -Float.MAX_VALUE;
            for (int i = 0; i < n; i++) {
                float v = logits[i] / TEMPERATURE;
                if (v > max) max = v;
            }
            float sum = 0f;
            for (int i = 0; i < n; i++) {
                float p = (float) Math.exp(logits[i] / TEMPERATURE - max);
                probs[i] = p;
                sum += p;
            }
            for (int i = 0; i < n; i++) probs[i] /= sum;
            System.arraycopy(probs, 0, sorted, 0, n);
            Arrays.sort(sorted, 0, n);
            float cumulative = 0f;
            float cutoff = 0f;
            for (int i = n - 1; i >= 0; i--) {
                cumulative += sorted[i];
                cutoff = sorted[i];
                if (cumulative >= TOP_P) break;
            }
            float total = 0f;
            for (int i = 0; i < n; i++) if (probs[i] >= cutoff) total += probs[i];
            double r = random.nextDouble() * total;
            int fallback = 0;
            for (int i = 0; i < n; i++) {
                float p = probs[i];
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
        String tokenizerConfigText = fs.read(dir + "/tokenizer_config.json");
        if (configText == null || tokenizerText == null) {
            throw new LlmException("model config/tokenizer are missing for " + repo + " (run 'dcllm clean' and download again)");
        }
        Path blobPath = fs.blobFilePath(dir + "/model.safetensors");
        if (blobPath == null || !Files.isRegularFile(blobPath)) {
            throw new LlmException("model weights are missing for " + repo + " (run 'dcllm clean' and download again)");
        }
        try {
            JsonObject configJson = JsonParser.parseString(configText).getAsJsonObject();
            DcosLlmModel.LlmConfig cfg = DcosLlmModel.LlmConfig.fromJson(configJson);
            ByteBuffer data;
            try (FileChannel channel = FileChannel.open(blobPath, StandardOpenOption.READ)) {
                long size = channel.size();
                if (size <= 0 || size > Integer.MAX_VALUE) throw new LlmException("model file is too large");
                MappedByteBuffer mapped = channel.map(FileChannel.MapMode.READ_ONLY, 0, size);
                mapped.order(ByteOrder.LITTLE_ENDIAN);
                data = mapped;
            }
            Map<String, DcosLlmModel.TensorMeta> header = DcosLlmModel.parseHeader(data);
            DcosLlmModel.Model model = new DcosLlmModel.Model(cfg, data, header);
            DcosLlmTokenizer tokenizer = DcosLlmTokenizer.load(tokenizerText);
            DcosLlmTokenizer.ChatTemplate template = DcosLlmTokenizer.ChatTemplate.create(tokenizer, tokenizerConfigText, configJson);
            return new ChatEngine(tokenizer, template, model);
        } catch (LlmException e) {
            throw e;
        } catch (Exception e) {
            throw new LlmException("failed to load model: " + e);
        }
    }
}
