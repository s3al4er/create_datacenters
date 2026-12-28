package com.createdatacenters.client;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Generic Hugging Face tokenizer.json implementation used by dcllm:
 *  - BPE (byte-level like GPT-2/Qwen/Llama-3 and SentencePiece-like with byte fallback)
 *  - Unigram (Viterbi segmentation) for SentencePiece models
 *  - ByteLevel / Split / Digits / Whitespace / Metaspace / Sequence pre-tokenizers
 *  - NFC/NFKC normalizers and added special tokens
 */
public final class DcosLlmTokenizer {
    private final Map<String, Integer> vocab = new HashMap<>();
    private final Map<Integer, String> idToToken = new HashMap<>();
    private final Map<String, Integer> addedByContent = new HashMap<>();
    private final Map<Integer, String> addedById = new HashMap<>();
    private final List<String> addedSorted = new ArrayList<>();
    private final Map<String, Integer> mergeRanks = new HashMap<>();
    private final Map<String, Double> unigramScores = new HashMap<>();
    private double unigramMinScore = 0.0;
    private int unigramMaxPiece = 0;
    private boolean byteLevel = false;
    private boolean byteFallback = false;
    private boolean metaspaceDecoder = false;
    private int unkId = -1;
    private boolean isUnigram = false;
    private String modelType = "";
    private JsonElement normalizer;
    private JsonElement preTokenizer;
    private final String[] byteToChar = new String[256];
    private final Map<Character, Integer> charToByte = new HashMap<>();
    private final Pattern gpt2Regex = Pattern.compile(
            "'s|'t|'re|'ve|'m|'ll|'d| ?\\p{L}+| ?\\p{N}+| ?[^\\s\\p{L}\\p{N}]+|\\s+(?!\\S)|\\s+");

    private DcosLlmTokenizer() {
        buildByteMaps();
    }

    public static DcosLlmTokenizer load(String json) {
        DcosLlmTokenizer t = new DcosLlmTokenizer();
        JsonObject root = JsonParser.parseString(json).getAsJsonObject();
        t.normalizer = root.get("normalizer");
        t.preTokenizer = root.get("pre_tokenizer");
        JsonObject model = root.getAsJsonObject("model");
        t.modelType = model.has("type") ? model.get("type").getAsString() : "";
        t.isUnigram = t.modelType.equalsIgnoreCase("Unigram");
        t.byteLevel = containsType(root.get("pre_tokenizer"), "ByteLevel") || containsType(root.get("decoder"), "ByteLevel");
        t.metaspaceDecoder = containsType(root.get("decoder"), "Metaspace");
        if (model.has("byte_fallback") && model.get("byte_fallback").isJsonPrimitive()) {
            t.byteFallback = model.get("byte_fallback").getAsBoolean();
        }
        if (model.has("unk_token") && model.get("unk_token").isJsonPrimitive()) {
            Integer id = t.encodeVocabLookup(model.get("unk_token").getAsString());
            if (id != null) t.unkId = id;
        }
        if (t.isUnigram) {
            JsonArray arr = model.getAsJsonArray("vocab");
            int id = 0;
            for (JsonElement el : arr) {
                if (el.isJsonArray()) {
                    JsonArray pair = el.getAsJsonArray();
                    String piece = pair.get(0).getAsString();
                    double score = pair.size() > 1 ? pair.get(1).getAsDouble() : 0.0;
                    t.vocab.put(piece, id);
                    t.idToToken.put(id, piece);
                    t.unigramScores.put(piece, score);
                    t.unigramMaxPiece = Math.max(t.unigramMaxPiece, piece.length());
                    id++;
                } else if (el.isJsonPrimitive()) {
                    String piece = el.getAsString();
                    t.vocab.put(piece, id);
                    t.idToToken.put(id, piece);
                    t.unigramScores.put(piece, 0.0);
                    t.unigramMaxPiece = Math.max(t.unigramMaxPiece, piece.length());
                    id++;
                }
            }
            for (double s : t.unigramScores.values()) t.unigramMinScore = Math.min(t.unigramMinScore, s);
        } else {
            JsonObject vocabObj = model.getAsJsonObject("vocab");
            if (vocabObj != null) {
                for (Map.Entry<String, JsonElement> e : vocabObj.entrySet()) {
                    int id = e.getValue().getAsInt();
                    t.vocab.put(e.getKey(), id);
                    t.idToToken.put(id, e.getKey());
                }
            }
            if (model.has("merges") && model.get("merges").isJsonArray()) {
                int rank = 0;
                for (JsonElement el : model.getAsJsonArray("merges")) {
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
                    t.mergeRanks.putIfAbsent(a + "\u0000" + b, rank++);
                }
            }
        }
        // Added tokens (special tokens + any extra tokens outside the base vocab).
        if (root.has("added_tokens") && root.get("added_tokens").isJsonArray()) {
            for (JsonElement el : root.getAsJsonArray("added_tokens")) {
                if (!el.isJsonObject()) continue;
                JsonObject obj = el.getAsJsonObject();
                int id = obj.get("id").getAsInt();
                String content = obj.get("content").getAsString();
                t.addedById.put(id, content);
                t.addedByContent.put(content, id);
                t.vocab.put(content, id);
                t.idToToken.put(id, content);
            }
        }
        // Unigram vocab can also have added tokens already handled above.
        t.addedSorted.addAll(t.addedByContent.keySet());
        t.addedSorted.sort(Comparator.comparingInt(String::length).reversed());
        if (!t.byteLevel && !t.isUnigram) {
            // Heuristic: sentencepiece BPE keeps ▁ in the vocab; GPT-style BPE uses Ġ/byte chars.
            t.byteLevel = t.vocab.containsKey("Ġ") || t.hasByteCharsInVocab();
        }
        return t;
    }

    private boolean hasByteCharsInVocab() {
        int hits = 0;
        for (String ch : byteToChar) if (vocab.containsKey(ch)) hits++;
        return hits > 200;
    }

    private Integer encodeVocabLookup(String s) {
        return vocab.get(s);
    }

    private static boolean containsType(JsonElement el, String type) {
        if (el == null || el.isJsonNull()) return false;
        if (el.isJsonObject()) {
            JsonObject o = el.getAsJsonObject();
            if (o.has("type") && o.get("type").isJsonPrimitive() && type.equals(o.get("type").getAsString())) return true;
            for (Map.Entry<String, JsonElement> e : o.entrySet()) {
                if (containsType(e.getValue(), type)) return true;
            }
        } else if (el.isJsonArray()) {
            for (JsonElement e : el.getAsJsonArray()) if (containsType(e, type)) return true;
        }
        return false;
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

    public Integer specialId(String content) {
        return addedByContent.get(content);
    }

    public boolean hasSpecial(String content) {
        return addedByContent.containsKey(content);
    }

    public boolean isByteLevel() {
        return byteLevel;
    }

    public int vocabSize() {
        int max = 0;
        for (int id : idToToken.keySet()) if (id > max) max = id;
        return max + 1;
    }

    /** Encodes plain text (special tokens are treated as ordinary text). */
    public int[] encode(String text) {
        if (text == null || text.isEmpty()) return new int[0];
        String normalized = normalize(text);
        List<Integer> out = new ArrayList<>();
        if (isUnigram) {
            encodeUnigram(normalized, out);
            return toArray(out);
        }
        List<String> pieces = new ArrayList<>();
        applyPreTokenizer(preTokenizer, normalized, pieces);
        for (String piece : pieces) {
            if (piece.isEmpty()) continue;
            List<String> tokens = new ArrayList<>();
            if (byteLevel) {
                byte[] bytes = piece.getBytes(StandardCharsets.UTF_8);
                for (byte b : bytes) tokens.add(byteToChar[b & 0xFF]);
            } else {
                for (int i = 0; i < piece.length(); i++) tokens.add(String.valueOf(piece.charAt(i)));
            }
            bpe(tokens);
            for (String tok : tokens) {
                Integer id = vocab.get(tok);
                if (id != null) {
                    out.add(id);
                    continue;
                }
                emitUnknown(tok, out);
            }
        }
        return toArray(out);
    }

    /** Encodes text while keeping known added/special tokens (<|im_start|>, <|user|>, ...) as single IDs. */
    public int[] encodeWithAddedTokens(String text) {
        if (text == null || text.isEmpty()) return new int[0];
        List<Integer> out = new ArrayList<>();
        StringBuilder normal = new StringBuilder();
        int i = 0;
        while (i < text.length()) {
            String matched = null;
            for (String token : addedSorted) {
                if (token.isEmpty() || !text.startsWith(token, i)) continue;
                matched = token;
                break;
            }
            if (matched != null) {
                if (normal.length() > 0) {
                    for (int id : encode(normal.toString())) out.add(id);
                    normal.setLength(0);
                }
                out.add(addedByContent.get(matched));
                i += matched.length();
            } else {
                normal.append(text.charAt(i++));
            }
        }
        if (normal.length() > 0) {
            for (int id : encode(normal.toString())) out.add(id);
        }
        return toArray(out);
    }

    private int[] toArray(List<Integer> list) {
        int[] arr = new int[list.size()];
        for (int i = 0; i < arr.length; i++) arr[i] = list.get(i);
        return arr;
    }

    private void emitUnknown(String tok, List<Integer> out) {
        if (byteFallback || byteLevel) {
            boolean allFallback = true;
            List<Integer> fallback = new ArrayList<>();
            for (byte b : tok.getBytes(StandardCharsets.UTF_8)) {
                String hex = String.format(" <0x%02X>", b & 0xFF).substring(1);
                Integer id = vocab.get(hex);
                if (id == null) {
                    allFallback = false;
                    break;
                }
                fallback.add(id);
            }
            if (allFallback && !fallback.isEmpty()) {
                out.addAll(fallback);
                return;
            }
        }
        if (unkId >= 0) out.add(unkId);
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

    private void encodeUnigram(String text, List<Integer> out) {
        String s = text.replace(' ', '▁');
        int n = s.length();
        if (n == 0) return;
        double[] best = new double[n + 1];
        int[] prev = new int[n + 1];
        int[] prevId = new int[n + 1];
        Arrays.fill(best, Double.NEGATIVE_INFINITY);
        Arrays.fill(prev, -1);
        best[0] = 0.0;
        double unkPenalty = unigramMinScore - 10.0;
        for (int i = 0; i < n; i++) {
            if (best[i] == Double.NEGATIVE_INFINITY) continue;
            int maxLen = Math.min(unigramMaxPiece, n - i);
            boolean matched = false;
            for (int len = 1; len <= maxLen; len++) {
                String piece = s.substring(i, i + len);
                Double score = unigramScores.get(piece);
                if (score == null) continue;
                double cand = best[i] + score;
                if (cand > best[i + len]) {
                    best[i + len] = cand;
                    prev[i + len] = i;
                    prevId[i + len] = vocab.getOrDefault(piece, unkId);
                    matched = true;
                }
            }
            // Fallback single char (unknown) so every string can be segmented.
            if (!matched || best[i + 1] == Double.NEGATIVE_INFINITY) {
                double cand = best[i] + unkPenalty;
                if (cand > best[i + 1]) {
                    best[i + 1] = cand;
                    prev[i + 1] = i;
                    prevId[i + 1] = unkId >= 0 ? unkId : 0;
                }
            }
        }
        List<Integer> ids = new ArrayList<>();
        int pos = n;
        while (pos > 0 && prev[pos] >= 0) {
            ids.add(prevId[pos]);
            pos = prev[pos];
        }
        for (int i = ids.size() - 1; i >= 0; i--) out.add(ids.get(i));
    }

    private String normalize(String text) {
        return applyNormalizer(normalizer, text);
    }

    private String applyNormalizer(JsonElement el, String text) {
        if (el == null || el.isJsonNull()) return text;
        if (el.isJsonArray()) {
            String s = text;
            for (JsonElement e : el.getAsJsonArray()) s = applyNormalizer(e, s);
            return s;
        }
        if (!el.isJsonObject()) return text;
        JsonObject o = el.getAsJsonObject();
        String type = o.has("type") ? o.get("type").getAsString() : "";
        switch (type) {
            case "NFC" -> { return Normalizer.normalize(text, Normalizer.Form.NFC); }
            case "NFKC" -> { return Normalizer.normalize(text, Normalizer.Form.NFKC); }
            case "NFD" -> { return Normalizer.normalize(text, Normalizer.Form.NFD); }
            case "NFKD" -> { return Normalizer.normalize(text, Normalizer.Form.NFKD); }
            case "Lowercase" -> { return text.toLowerCase(Locale.ROOT); }
            case "Strip" -> { return text.trim(); }
            case "Prepend" -> {
                String p = o.has("prepend") ? o.get("prepend").getAsString() : "";
                return p + text;
            }
            case "Append" -> {
                String p = o.has("append") ? o.get("append").getAsString() : "";
                return text + p;
            }
            case "Replace" -> {
                String pattern = extractPattern(o.get("pattern"));
                String content = o.has("content") ? o.get("content").getAsString() : "";
                if (pattern != null) {
                    try { return text.replaceAll(pattern, content); } catch (Exception ignored) {}
                }
                return text;
            }
            case "Sequence" -> {
                JsonElement list = o.has("normalizers") ? o.get("normalizers") : null;
                if (list != null && list.isJsonArray()) {
                    String s = text;
                    for (JsonElement e : list.getAsJsonArray()) s = applyNormalizer(e, s);
                    return s;
                }
                return text;
            }
            default -> { return text; }
        }
    }

    private void applyPreTokenizer(JsonElement el, String text, List<String> out) {
        if (el == null || el.isJsonNull()) {
            if (!text.isEmpty()) out.add(text);
            return;
        }
        if (el.isJsonArray()) {
            for (JsonElement e : el.getAsJsonArray()) applyPreTokenizer(e, text, out);
            return;
        }
        if (!el.isJsonObject()) {
            if (!text.isEmpty()) out.add(text);
            return;
        }
        JsonObject o = el.getAsJsonObject();
        String type = o.has("type") ? o.get("type").getAsString() : "";
        switch (type) {
            case "Sequence" -> {
                List<String> current = new ArrayList<>();
                if (!text.isEmpty()) current.add(text);
                JsonElement list = o.get("pretokenizers");
                if (list != null && list.isJsonArray()) {
                    for (JsonElement sub : list.getAsJsonArray()) {
                        List<String> next = new ArrayList<>();
                        for (String piece : current) applyPreTokenizer(sub, piece, next);
                        current = next;
                    }
                }
                out.addAll(current);
            }
            case "Split" -> {
                String pattern = extractPattern(o.get("pattern"));
                String behavior = o.has("behavior") ? o.get("behavior").getAsString() : "Isolated";
                boolean invert = o.has("invert") && o.get("invert").getAsBoolean();
                if (pattern == null) {
                    if (!text.isEmpty()) out.add(text);
                    return;
                }
                Pattern p;
                try { p = Pattern.compile(pattern); } catch (Exception e) {
                    if (!text.isEmpty()) out.add(text);
                    return;
                }
                Matcher m = p.matcher(text);
                int last = 0;
                boolean pendingMergeNext = false;
                while (m.find()) {
                    boolean isMatch = !invert;
                    if (!isMatch) {
                        // inverted: non-matches are isolated and matches stay in gaps
                        if (m.start() > last) {
                            String piece = text.substring(last, m.start());
                            if (pendingMergeNext) { appendMerged(out, piece); pendingMergeNext = false; }
                            else if (!piece.isEmpty()) out.add(piece);
                        }
                        String match = m.group();
                        if (!match.isEmpty()) out.add(match);
                    } else {
                        if (m.start() > last) {
                            String gap = text.substring(last, m.start());
                            if (behavior.equals("MergedWithNext")) {
                                pendingMergeNext = true;
                                if (!gap.isEmpty()) out.add(gap);
                            } else if (!gap.isEmpty()) out.add(gap);
                        }
                        String match = m.group();
                        if (!match.isEmpty()) {
                            if (behavior.equals("Removed")) {
                                // drop
                            } else if (behavior.equals("MergedWithPrevious") && !out.isEmpty()) {
                                int idx = out.size() - 1;
                                out.set(idx, out.get(idx) + match);
                            } else if (behavior.equals("MergedWithNext")) {
                                pendingMergeNext = true;
                                out.add(match);
                            } else { // Isolated
                                out.add(match);
                            }
                        }
                    }
                    last = m.end();
                }
                if (last < text.length()) {
                    String tail = text.substring(last);
                    if (pendingMergeNext && !out.isEmpty()) {
                        int idx = out.size() - 1;
                        out.set(idx, out.get(idx) + tail);
                    } else if (!tail.isEmpty()) out.add(tail);
                }
            }
            case "Digits" -> {
                boolean individual = o.has("individual_digits") && o.get("individual_digits").getAsBoolean();
                StringBuilder buf = new StringBuilder();
                for (int i = 0; i < text.length(); i++) {
                    char c = text.charAt(i);
                    if (Character.isDigit(c)) {
                        if (buf.length() > 0) { out.add(buf.toString()); buf.setLength(0); }
                        if (individual) out.add(String.valueOf(c));
                        else {
                            int j = i + 1;
                            while (j < text.length() && Character.isDigit(text.charAt(j))) j++;
                            out.add(text.substring(i, j));
                            i = j - 1;
                        }
                    } else {
                        buf.append(c);
                    }
                }
                if (buf.length() > 0) out.add(buf.toString());
            }
            case "ByteLevel" -> {
                boolean useRegex = !o.has("use_regex") || o.get("use_regex").getAsBoolean();
                boolean addPrefix = o.has("add_prefix_space") && o.get("add_prefix_space").getAsBoolean();
                String s = text;
                if (addPrefix && !s.startsWith(" ")) s = " " + s;
                if (!useRegex) {
                    if (!s.isEmpty()) out.add(s);
                    return;
                }
                Matcher m = gpt2Regex.matcher(s);
                while (m.find()) {
                    String piece = m.group();
                    if (!piece.isEmpty()) out.add(piece);
                }
            }
            case "Metaspace" -> {
                boolean addPrefix = !o.has("add_prefix_space") || o.get("add_prefix_space").getAsBoolean();
                String replacement = o.has("replacement") ? o.get("replacement").getAsString() : "▁";
                String s = (addPrefix && !text.startsWith(" ") ? " " : "") + text;
                s = s.replace(" ", replacement);
                if (!s.isEmpty()) out.add(s);
            }
            case "Whitespace" -> {
                for (String piece : text.split("\\s+")) if (!piece.isEmpty()) out.add(piece);
            }
            default -> {
                if (!text.isEmpty()) out.add(text);
            }
        }
    }

    private static void appendMerged(List<String> out, String piece) {
        if (out.isEmpty()) out.add(piece);
        else out.set(out.size() - 1, out.get(out.size() - 1) + piece);
    }

    private static String extractPattern(JsonElement el) {
        if (el == null || el.isJsonNull()) return null;
        if (el.isJsonPrimitive()) return el.getAsString();
        if (el.isJsonObject()) {
            JsonObject o = el.getAsJsonObject();
            if (o.has("Regex")) return o.get("Regex").getAsString();
            if (o.has("String")) return Pattern.quote(o.get("String").getAsString());
            if (o.has("pattern")) return extractPattern(o.get("pattern"));
        }
        return null;
    }

    public String decode(List<Integer> ids) {
        if (byteLevel) {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            StringBuilder out = new StringBuilder();
            for (int id : ids) {
                String special = addedById.get(id);
                if (special != null) {
                    flushBytes(bytes, out);
                    out.append(special);
                    continue;
                }
                String tok = idToToken.get(id);
                if (tok == null) continue;
                if (tok.length() == 6 && tok.startsWith("<0x") && tok.endsWith(">")) {
                    try {
                        bytes.write(Integer.parseInt(tok.substring(3, 5), 16));
                        continue;
                    } catch (NumberFormatException ignored) {
                    }
                }
                for (int i = 0; i < tok.length(); i++) {
                    Integer b = charToByte.get(tok.charAt(i));
                    if (b != null) bytes.write(b);
                }
            }
            flushBytes(bytes, out);
            return out.toString();
        }
        StringBuilder out = new StringBuilder();
        for (int id : ids) {
            String special = addedById.get(id);
            if (special != null) {
                out.append(special);
                continue;
            }
            String tok = idToToken.get(id);
            if (tok == null) continue;
            if (tok.length() == 6 && tok.startsWith("<0x") && tok.endsWith(">")) {
                try {
                    out.append((char) Integer.parseInt(tok.substring(3, 5), 16));
                    continue;
                } catch (NumberFormatException ignored) {
                }
            }
            if (metaspaceDecoder) tok = tok.replace("▁", " ");
            out.append(tok);
        }
        return out.toString();
    }

    private static void flushBytes(ByteArrayOutputStream bytes, StringBuilder out) {
        if (bytes.size() == 0) return;
        out.append(new String(bytes.toByteArray(), StandardCharsets.UTF_8));
        bytes.reset();
    }

    // --- chat templates ----------------------------------------------------------------------

    public static final class ChatTemplate {
        private enum Kind { CHATML, LLAMA3, PETUH, INST, PLAIN }
        private final DcosLlmTokenizer tokenizer;
        private final Kind kind;
        private final Set<Integer> stopIds = new HashSet<>();

        private ChatTemplate(DcosLlmTokenizer tokenizer, Kind kind) {
            this.tokenizer = tokenizer;
            this.kind = kind;
        }

        public static ChatTemplate create(DcosLlmTokenizer tokenizer, String tokenizerConfigJson, JsonObject modelConfig) {
            boolean hasImStart = tokenizer.hasSpecial("<|im_start|>") && tokenizer.hasSpecial("<|im_end|>");
            boolean hasLlama3 = tokenizer.hasSpecial("<|start_header_id|>") && tokenizer.hasSpecial("<|end_header_id|>") && tokenizer.hasSpecial("<|eot_id|>");
            boolean hasPetuh = tokenizer.hasSpecial("<|user|>") && tokenizer.hasSpecial("<|assistant|>") && tokenizer.hasSpecial("<|end|>");
            String chatTemplate = "";
            if (tokenizerConfigJson != null) {
                try {
                    JsonObject tc = JsonParser.parseString(tokenizerConfigJson).getAsJsonObject();
                    if (tc.has("chat_template") && tc.get("chat_template").isJsonPrimitive()) {
                        chatTemplate = tc.get("chat_template").getAsString();
                    }
                    if (tc.has("eos_token")) {
                        String eos = extractTokenContent(tc.get("eos_token"));
                        if (eos != null) {
                            Integer id = tokenizer.specialId(eos);
                            if (id != null) {
                                // stop token is added below by kind; remember eos via stop set
                            }
                        }
                    }
                } catch (Exception ignored) {
                }
            }
            Kind kind;
            if (hasImStart) kind = Kind.CHATML;
            else if (hasLlama3) kind = Kind.LLAMA3;
            else if (hasPetuh) kind = Kind.PETUH;
            else if (chatTemplate.contains("[INST]")) kind = Kind.INST;
            else kind = Kind.PLAIN;
            ChatTemplate t = new ChatTemplate(tokenizer, kind);
            switch (kind) {
                case CHATML -> addStop(t, "<|im_end|>");
                case LLAMA3 -> addStop(t, "<|eot_id|>");
                case PETUH -> addStop(t, "<|end|>");
                default -> {}
            }
            addConfigStops(t, modelConfig, tokenizerConfigJson);
            addStop(t, "<|endoftext|>");
            return t;
        }

        private static void addConfigStops(ChatTemplate t, JsonObject modelConfig, String tokenizerConfigJson) {
            if (modelConfig != null && modelConfig.has("eos_token_id")) {
                JsonElement e = modelConfig.get("eos_token_id");
                if (e.isJsonArray()) {
                    for (JsonElement x : e.getAsJsonArray()) if (x.isJsonPrimitive()) t.stopIds.add(x.getAsInt());
                } else if (e.isJsonPrimitive()) {
                    t.stopIds.add(e.getAsInt());
                }
            }
            if (tokenizerConfigJson != null) {
                try {
                    JsonObject tc = JsonParser.parseString(tokenizerConfigJson).getAsJsonObject();
                    if (tc.has("eos_token")) {
                        String eos = extractTokenContent(tc.get("eos_token"));
                        if (eos != null) {
                            Integer id = t.tokenizer.specialId(eos);
                            if (id != null) t.stopIds.add(id);
                            Integer vocabId = t.tokenizer.vocab.get(eos);
                            if (vocabId != null) t.stopIds.add(vocabId);
                        }
                    }
                } catch (Exception ignored) {
                }
            }
        }

        private static void addStop(ChatTemplate t, String content) {
            Integer id = t.tokenizer.specialId(content);
            if (id != null) t.stopIds.add(id);
        }

        private static String extractTokenContent(JsonElement el) {
            if (el == null || el.isJsonNull()) return null;
            if (el.isJsonPrimitive()) return el.getAsString();
            if (el.isJsonObject()) {
                JsonObject o = el.getAsJsonObject();
                if (o.has("content") && o.get("content").isJsonPrimitive()) return o.get("content").getAsString();
            }
            return null;
        }

        public boolean isStop(int id) {
            return stopIds.contains(id);
        }

        public int[] formatTurn(String userText, boolean first) {
            String msg = userText == null ? "" : userText;
            String text;
            switch (kind) {
                case CHATML -> text = (first ? "" : "\n")
                        + "<|im_start|>user\n" + msg + "<|im_end|>\n"
                        + "<|im_start|>assistant\n";
                case LLAMA3 -> text = (first && tokenizer.hasSpecial("<|begin_of_text|>") ? "<|begin_of_text|>" : "")
                        + "<|start_header_id|>user<|end_header_id|>\n\n" + msg
                        + "<|eot_id|><|start_header_id|>assistant<|end_header_id|>\n\n";
                case PETUH -> text = "<|user|>" + msg + "<|assistant|>";
                case INST -> text = (first ? "" : " ") + "[INST] " + msg + " [/INST]";
                default -> text = msg + "\n";
            }
            return tokenizer.encodeWithAddedTokens(text);
        }
    }
}
