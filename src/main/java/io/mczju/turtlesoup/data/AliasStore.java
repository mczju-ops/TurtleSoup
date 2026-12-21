package io.mczju.turtlesoup.data;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonParseException;
import com.google.gson.reflect.TypeToken;
import io.mczju.turtlesoup.knowledge.KnowledgeSnapshot;
import org.bukkit.plugin.Plugin;

import java.io.IOException;
import java.lang.reflect.Type;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/** Persistent admin aliases. Aliases only extend search text and never change official facts. */
public final class AliasStore {
    public static final int MAX_ALIAS_LENGTH = 64;
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();
    private static final Type MAP_TYPE = new TypeToken<Map<String, List<String>>>() { }.getType();

    private final Plugin plugin;
    private final KnowledgeSnapshot snapshot;
    private final Path file;
    private final Map<String, LinkedHashSet<String>> aliases = new LinkedHashMap<>();

    public AliasStore(Plugin plugin, KnowledgeSnapshot snapshot) {
        this.plugin = plugin;
        this.snapshot = snapshot;
        this.file = plugin.getDataFolder().toPath().resolve("aliases.json");
        load();
    }

    public Set<String> aliasesFor(String itemId) {
        Set<String> values = aliases.get(itemId);
        return values == null ? Set.of() : Collections.unmodifiableSet(values);
    }

    public Map<String, Set<String>> all() {
        Map<String, Set<String>> out = new LinkedHashMap<>();
        for (Map.Entry<String, LinkedHashSet<String>> e : aliases.entrySet()) {
            out.put(e.getKey(), Collections.unmodifiableSet(e.getValue()));
        }
        return Collections.unmodifiableMap(out);
    }

    public Result add(String itemId, String rawAlias) {
        if (!snapshot.hasItem(itemId)) return Result.invalid("别名只能指向生存可遇见池中的物品。");
        String alias = normalize(rawAlias);
        if (alias == null) return Result.invalid("别名必须为 1–64 个非控制字符。");
        LinkedHashSet<String> existing = aliases.computeIfAbsent(itemId, k -> new LinkedHashSet<>());
        if (!existing.add(alias)) return Result.invalid("该物品已经拥有这个别名。");
        if (!persist()) {
            existing.remove(alias);
            if (existing.isEmpty()) aliases.remove(itemId);
            return Result.failed("别名保存失败，保留旧的别名表。");
        }
        return Result.ok("已给 " + snapshot.zhName(itemId) + " 添加别名「" + alias + "」。");
    }

    public Result remove(String itemId, String rawAlias) {
        if (!snapshot.hasItem(itemId)) return Result.invalid("物品不在生存可遇见池中。");
        String alias = normalize(rawAlias);
        LinkedHashSet<String> existing = aliases.get(itemId);
        if (alias == null || existing == null || !existing.contains(alias)) {
            return Result.invalid("该物品没有这个别名。");
        }
        existing.remove(alias);
        if (existing.isEmpty()) aliases.remove(itemId);
        if (!persist()) {
            aliases.computeIfAbsent(itemId, k -> new LinkedHashSet<>()).add(alias);
            return Result.failed("别名保存失败，保留旧的别名表。");
        }
        return Result.ok("已从 " + snapshot.zhName(itemId) + " 删除别名「" + alias + "」。");
    }

    public Result list(String itemId) {
        if (itemId != null && !itemId.isBlank()) {
            if (!snapshot.hasItem(itemId)) return Result.invalid("物品不在生存可遇见池中。");
            Set<String> values = aliasesFor(itemId);
            return Result.ok(values.isEmpty() ? snapshot.zhName(itemId) + " 没有别名。"
                    : snapshot.zhName(itemId) + " 的别名：" + String.join("、", values));
        }
        if (aliases.isEmpty()) return Result.ok("当前没有任何别名。");
        List<String> lines = new ArrayList<>();
        for (Map.Entry<String, LinkedHashSet<String>> e : aliases.entrySet()) {
            lines.add(snapshot.zhName(e.getKey()) + "（" + e.getKey() + "）："
                    + String.join("、", e.getValue()));
        }
        return Result.ok(String.join("\n", lines));
    }

    /** Normalizes aliases for persistence while search itself remains case-insensitive regex. */
    public static String normalize(String raw) {
        if (raw == null) return null;
        String trimmed = raw.trim().replaceAll("\\s+", " ");
        if (trimmed.isEmpty() || trimmed.length() > MAX_ALIAS_LENGTH) return null;
        for (int i = 0; i < trimmed.length(); i++) {
            char c = trimmed.charAt(i);
            if (Character.isISOControl(c)) return null;
        }
        // NFKC makes full-width/half-width search text predictable; keep literal case.
        return java.text.Normalizer.normalize(trimmed, java.text.Normalizer.Form.NFKC);
    }

    public static boolean matchesAliasQuery(String alias, String lowerQuery) {
        return alias.toLowerCase(Locale.ROOT).contains(lowerQuery);
    }

    private void load() {
        if (!Files.isRegularFile(file)) return;
        try {
            Map<String, List<String>> raw = GSON.fromJson(Files.readString(file, StandardCharsets.UTF_8), MAP_TYPE);
            if (raw == null) return;
            for (Map.Entry<String, List<String>> e : raw.entrySet()) {
                if (!snapshot.hasItem(e.getKey()) || e.getValue() == null) continue;
                for (String value : e.getValue()) {
                    String normalized = normalize(value);
                    if (normalized != null) aliases.computeIfAbsent(e.getKey(), k -> new LinkedHashSet<>()).add(normalized);
                }
            }
        } catch (IOException | JsonParseException ex) {
            plugin.getLogger().warning("别名表读取失败，保留空别名表: " + ex.getMessage());
        }
    }

    private boolean persist() {
        Map<String, List<String>> raw = new LinkedHashMap<>();
        for (Map.Entry<String, LinkedHashSet<String>> e : aliases.entrySet()) raw.put(e.getKey(), List.copyOf(e.getValue()));
        try {
            Path parent = file.toAbsolutePath().getParent();
            if (parent != null) Files.createDirectories(parent);
            Path temp = file.resolveSibling(file.getFileName() + ".tmp");
            Files.writeString(temp, GSON.toJson(raw, MAP_TYPE), StandardCharsets.UTF_8);
            try {
                Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (IOException atomicUnsupported) {
                Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
            }
            return true;
        } catch (IOException ex) {
            plugin.getLogger().warning("别名表保存失败: " + ex.getMessage());
            return false;
        }
    }

    public record Result(boolean success, String message) {
        public static Result ok(String message) { return new Result(true, message); }
        public static Result invalid(String message) { return new Result(false, message); }
        public static Result failed(String message) { return new Result(false, message); }
    }
}
