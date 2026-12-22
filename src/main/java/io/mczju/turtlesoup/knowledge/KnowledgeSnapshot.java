package io.mczju.turtlesoup.knowledge;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Immutable, bundled Java Edition 26.2 knowledge snapshot.
 *
 * <p>The JSON is generated offline by {@code tools/knowledge/generate_snapshot.py}.
 * This class only reads and validates it; it never consults the network, a model,
 * or live server state to fill a missing answer.</p>
 */
public final class KnowledgeSnapshot {
    public static final String RESOURCE = "/knowledge/minecraft-26.2.snapshot.json";
    public static final String DIGEST_RESOURCE = "/knowledge/minecraft-26.2.snapshot.json.sha256";
    public static final String EXPECTED_MINECRAFT_VERSION = "26.2";

    private final String rawSha256;
    private final JsonObject root;
    private final Map<String, JsonObject> items;
    private final Map<String, JsonObject> leafCatalog;
    private final Map<String, JsonObject> leavesById;
    private final Map<String, JsonObject> nodesById;
    private final JsonObject treeRoot;

    private KnowledgeSnapshot(String rawSha256, JsonObject root) {
        this.rawSha256 = rawSha256;
        this.root = root;
        Map<String, JsonObject> itemMap = new LinkedHashMap<>();
        for (Map.Entry<String, JsonElement> e : root.getAsJsonObject("items").entrySet()) {
            itemMap.put(e.getKey(), e.getValue().getAsJsonObject());
        }
        this.items = Collections.unmodifiableMap(itemMap);

        Map<String, JsonObject> leafMap = new LinkedHashMap<>();
        Map<String, JsonObject> leaves = new LinkedHashMap<>();
        for (JsonElement e : root.getAsJsonArray("leafCatalog")) {
            JsonObject leaf = e.getAsJsonObject();
            String id = leaf.get("id").getAsString();
            if (leafMap.put(id, leaf) != null) {
                throw new IllegalArgumentException("duplicate leaf catalog id: " + id);
            }
            if (leaf.has("key")) leaves.put(leaf.get("key").getAsString(), leaf);
        }
        this.leafCatalog = Collections.unmodifiableMap(leafMap);
        this.leavesById = Collections.unmodifiableMap(leaves);

        Map<String, JsonObject> nodeMap = new LinkedHashMap<>();
        JsonObject tree = root.getAsJsonObject("tree");
        collectNodes(tree, nodeMap);
        this.nodesById = Collections.unmodifiableMap(nodeMap);
        this.treeRoot = tree;
        validate();
    }

    /** Load and verify the snapshot bundled in the plugin jar. */
    public static KnowledgeSnapshot loadBundled() {
        try (InputStream json = KnowledgeSnapshot.class.getResourceAsStream(RESOURCE);
             InputStream digest = KnowledgeSnapshot.class.getResourceAsStream(DIGEST_RESOURCE)) {
            if (json == null || digest == null) {
                throw new SnapshotException("缺少内置 26.2 知识快照或摘要资源");
            }
            byte[] bytes = json.readAllBytes();
            String expected = new String(digest.readAllBytes(), StandardCharsets.US_ASCII).trim().toLowerCase();
            return fromBytes(bytes, expected);
        } catch (IOException e) {
            throw new SnapshotException("读取内置 26.2 知识快照失败", e);
        }
    }

    /** Load a snapshot and its adjacent {@code .sha256} digest for tests and tooling. */
    public static KnowledgeSnapshot load(Path snapshotFile) {
        try {
            Path digestFile = Path.of(snapshotFile.toString() + ".sha256");
            if (!Files.isRegularFile(digestFile)) {
                throw new SnapshotException("缺少知识快照摘要文件: " + digestFile);
            }
            String expected = Files.readString(digestFile, StandardCharsets.US_ASCII).trim().toLowerCase();
            return fromBytes(Files.readAllBytes(snapshotFile), expected);
        } catch (IOException e) {
            throw new SnapshotException("读取知识快照失败: " + snapshotFile, e);
        }
    }

    public static KnowledgeSnapshot fromBytes(byte[] bytes, String expectedSha256) {
        String actual = sha256(bytes);
        if (expectedSha256 == null || !actual.equalsIgnoreCase(expectedSha256.trim())) {
            throw new SnapshotException("知识快照内容哈希校验失败");
        }
        try {
            JsonElement parsed = JsonParser.parseString(new String(bytes, StandardCharsets.UTF_8));
            if (!parsed.isJsonObject()) throw new SnapshotException("知识快照根节点不是对象");
            return new KnowledgeSnapshot(actual, parsed.getAsJsonObject());
        } catch (JsonParseException e) {
            throw new SnapshotException("知识快照 JSON 解析失败", e);
        }
    }

    private static String sha256(byte[] bytes) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(bytes);
            StringBuilder sb = new StringBuilder(digest.length * 2);
            for (byte b : digest) sb.append(String.format("%02x", b));
            return sb.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void collectNodes(JsonObject node, Map<String, JsonObject> out) {
        String id = node.get("id").getAsString();
        if (out.put(id, node) != null) throw new IllegalArgumentException("duplicate tree node id: " + id);
        if (node.has("children")) {
            for (JsonElement child : node.getAsJsonArray("children")) {
                collectNodes(child.getAsJsonObject(), out);
            }
        }
    }

    public String rawSha256() { return rawSha256; }
    public String snapshotVersion() { return root.get("snapshotVersion").getAsString(); }
    public String minecraftVersion() { return root.get("minecraftVersion").getAsString(); }
    public String contentHash() { return root.get("contentHash").getAsString(); }
    public int itemCount() { return items.size(); }
    public Set<String> itemIds() { return items.keySet(); }

    public JsonObject item(String id) { return items.get(id); }
    public boolean hasItem(String id) { return items.containsKey(id); }
    public String zhName(String id) { return text(itemOrThrow(id), "zhName"); }
    public String enName(String id) { return text(itemOrThrow(id), "enName"); }
    public String icon(String id) { return text(itemOrThrow(id), "icon"); }
    public String difficulty(String id) { return text(itemOrThrow(id), "difficulty"); }
    public String firstVersion(String id) { return text(itemOrThrow(id), "firstVersion"); }
    public boolean hasBlockForm(String id) { return itemOrThrow(id).get("hasBlockForm").getAsBoolean(); }

    /** Returns TRUE/FALSE, or null when the value is a determined "无法回答". */
    public Boolean booleanFact(String itemId, String key) {
        JsonObject item = itemOrThrow(itemId);
        JsonObject booleans = item.getAsJsonObject("booleans");
        JsonElement value = booleans.get(key);
        if (value == null || value.isJsonNull()) return null;
        return value.getAsBoolean();
    }

    /** Returns the numeric fact, or null when this item has no such applicable numeric attribute. */
    public Integer numberFact(String itemId, String metric) {
        JsonObject numbers = itemOrThrow(itemId).getAsJsonObject("numbers");
        JsonElement value = numbers.get(metric);
        return value == null || value.isJsonNull() ? null : value.getAsInt();
    }

    /** Returns the partial attribute string/value, or null when not applicable. */
    public Object attributeFact(String itemId, String metric) {
        JsonElement value = itemOrThrow(itemId).getAsJsonObject("attributes").get(metric);
        if (value == null || value.isJsonNull()) return null;
        if (value.isJsonPrimitive() && value.getAsJsonPrimitive().isBoolean()) return value.getAsBoolean();
        return value.getAsString();
    }

    public JsonObject category(String categoryId) {
        for (JsonElement e : root.getAsJsonArray("categories")) {
            JsonObject c = e.getAsJsonObject();
            if (c.get("id").getAsString().equals(categoryId)) return c;
        }
        return null;
    }

    public JsonObject leafCatalog(String leafId) { return leafCatalog.get(leafId); }
    public JsonObject leafByKey(String key) { return leavesById.get(key); }
    public JsonObject treeRoot() { return treeRoot; }
    public JsonObject node(String nodeId) { return nodesById.get(nodeId); }
    public JsonObject locations() { return root.getAsJsonObject("locations"); }
    public JsonArray leafCatalogValues() { return root.getAsJsonArray("leafCatalog"); }
    public JsonObject reverseRecipes() { return root.getAsJsonObject("reverseRecipes"); }
    public JsonObject harvest() { return root.getAsJsonObject("harvest"); }
    public JsonObject raw() { return root; }

    public boolean reverseRecipeContains(String process, String ingredientId, String resultId) {
        JsonObject processMap = reverseRecipes().getAsJsonObject(process);
        if (processMap == null) return false;
        JsonElement results = processMap.get(ingredientId);
        if (results == null || !results.isJsonArray()) return false;
        for (JsonElement r : results.getAsJsonArray()) if (r.getAsString().equals(resultId)) return true;
        return false;
    }

    private JsonObject itemOrThrow(String id) {
        JsonObject item = items.get(id);
        if (item == null) throw new IllegalArgumentException("unknown TurtleSoup item id: " + id);
        return item;
    }

    private static String text(JsonObject o, String key) {
        JsonElement e = o.get(key);
        return e == null || e.isJsonNull() ? "" : e.getAsString();
    }

    private void validate() {
        List<String> errors = new ArrayList<>();
        if (optInt("formatVersion", 0) != 1) errors.add("不支持的知识快照格式版本");
        if (!EXPECTED_MINECRAFT_VERSION.equals(minecraftVersion())) {
            errors.add("知识快照 Minecraft 版本不是 26.2: " + minecraftVersion());
        }
        if (!snapshotVersion().startsWith("minecraft-26.2-")) {
            errors.add("知识快照版本标识无效: " + snapshotVersion());
        }
        String hash = contentHash();
        if (!hash.matches("[0-9a-f]{64}")) errors.add("contentHash 不是 SHA-256 十六进制值");
        if (items.isEmpty()) errors.add("知识快照没有任何入池物品");

        Map<String, Integer> pools = new HashMap<>();
        for (Map.Entry<String, JsonObject> e : items.entrySet()) {
            String id = e.getKey();
            JsonObject item = e.getValue();
            if (!id.equals(text(item, "id"))) errors.add("物品 ID 与键不一致: " + id);
            String d = text(item, "difficulty");
            pools.merge(d, 1, Integer::sum);
            if (text(item, "zhName").isBlank() || text(item, "enName").isBlank()) {
                errors.add("物品缺少官方名称: " + id);
            }
            if (!item.has("booleans") || !item.has("numbers") || !item.has("attributes")) {
                errors.add("物品事实结构不完整: " + id);
            }
            if (!text(item, "firstVersion").matches("\\d+(\\.\\d+)+")) {
                errors.add("物品首次加入版本无效: " + id);
            }
        }
        for (String d : List.of("NORMAL", "HARD", "EXPERT")) {
            if (pools.getOrDefault(d, 0) == 0) errors.add("难度池为空: " + d);
        }
        if (pools.keySet().stream().anyMatch(k -> !Set.of("NORMAL", "HARD", "EXPERT").contains(k))) {
            errors.add("存在未知难度等级");
        }

        // Every compiled tree leaf must exist in the leaf catalog, and every leaf
        // catalog entry must be reachable from the compiled tree.
        Set<String> referenced = new HashSet<>();
        collectReferencedLeaves(treeRoot, referenced, errors);
        for (String leafId : referenced) {
            if (!leafCatalog.containsKey(leafId)) errors.add("题树引用了不存在的叶子: " + leafId);
        }
        for (String leafId : leafCatalog.keySet()) {
            if (!referenced.contains(leafId)) errors.add("叶子目录项不可从题树到达: " + leafId);
        }

        // Explicit coverage: total boolean predicates must exist for every item;
        // block-only predicates must exist only for block-form items (except the
        // explicitly partial oxidizable predicate, which may be unavailable).
        for (JsonObject leaf : leafCatalog.values()) {
            if (!leaf.has("key")) continue;
            String key = leaf.get("key").getAsString();
            boolean blockOnly = leaf.has("blockOnly") && leaf.get("blockOnly").getAsBoolean();
            boolean partial = leaf.has("partialBlock") && leaf.get("partialBlock").getAsBoolean();
            for (Map.Entry<String, JsonObject> e : items.entrySet()) {
                String id = e.getKey();
                JsonObject item = e.getValue();
                boolean has = item.getAsJsonObject("booleans").has(key);
                boolean hasBlock = item.get("hasBlockForm").getAsBoolean();
                if (blockOnly) {
                    if (!hasBlock && has) errors.add("非方块物品含有仅方块事实: " + id + "/" + key);
                    if (hasBlock && !partial && !has) errors.add("方块物品缺少事实: " + id + "/" + key);
                } else if (!has) {
                    errors.add("布尔谓词覆盖缺失: " + id + "/" + key);
                }
            }
        }

        // The reverse recipe index must only reference known items and must be deterministic.
        for (Map.Entry<String, JsonElement> proc : reverseRecipes().entrySet()) {
            JsonObject ingredients = proc.getValue().getAsJsonObject();
            for (Map.Entry<String, JsonElement> ing : ingredients.entrySet()) {
                if (!items.containsKey(ing.getKey())) errors.add("反向配方含未知原料: " + ing.getKey());
                for (JsonElement r : ing.getValue().getAsJsonArray()) {
                    if (!items.containsKey(r.getAsString())) errors.add("反向配方含未知产物: " + r.getAsString());
                }
            }
        }

        // Tool facts are grouped by the audited question family and tool class.
        // Every true entry must be a block-form item; non-blocks answer "无法回答".
        JsonObject harvestFacts = root.getAsJsonObject("harvest");
        if (harvestFacts == null) {
            errors.add("知识快照缺少工具采集事实");
        } else {
            for (String mode : List.of("speed", "drop")) {
                JsonObject group = harvestFacts.getAsJsonObject(mode);
                if (group == null) {
                    errors.add("工具采集事实缺少分组: " + mode);
                    continue;
                }
                for (Map.Entry<String, JsonElement> tool : group.entrySet()) {
                    if (!tool.getValue().isJsonArray()) {
                        errors.add("工具采集事实不是数组: " + mode + "/" + tool.getKey());
                        continue;
                    }
                    for (JsonElement value : tool.getValue().getAsJsonArray()) {
                        String id = value.getAsString();
                        JsonObject item = items.get(id);
                        if (item == null) errors.add("工具采集事实含未知物品: " + id);
                        else if (!item.get("hasBlockForm").getAsBoolean()) {
                            errors.add("工具采集事实含非方块物品: " + id);
                        }
                    }
                }
            }
        }

        if (!errors.isEmpty()) {
            throw new SnapshotException("知识快照门禁失败（" + errors.size() + " 项）:\n - " + String.join("\n - ", errors));
        }
    }

    private void collectReferencedLeaves(JsonObject node, Set<String> referenced, List<String> errors) {
        if (node.has("leafId")) referenced.add(node.get("leafId").getAsString());
        if (node.has("children")) {
            for (JsonElement child : node.getAsJsonArray("children")) {
                collectReferencedLeaves(child.getAsJsonObject(), referenced, errors);
            }
        }
    }

    private int optInt(String key, int fallback) {
        JsonElement e = root.get(key);
        return e == null || e.isJsonNull() ? fallback : e.getAsInt();
    }

    public static final class SnapshotException extends RuntimeException {
        public SnapshotException(String message) { super(message); }
        public SnapshotException(String message, Throwable cause) { super(message, cause); }
    }
}
