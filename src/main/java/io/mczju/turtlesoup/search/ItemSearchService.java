package io.mczju.turtlesoup.search;

import io.mczju.turtlesoup.knowledge.KnowledgeSnapshot;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/** Pure regex item search over only the survival-visible snapshot pool. */
public final class ItemSearchService {
    public static final int MAX_QUERY_LENGTH = 64;

    private ItemSearchService() {
    }

    public static Outcome search(KnowledgeSnapshot snapshot, Map<String, Set<String>> aliases, String rawQuery) {
        if (rawQuery == null || rawQuery.trim().isEmpty()) {
            return new Outcome(Status.INVALID, List.of(), "请输入搜索内容。");
        }
        String query = rawQuery;
        if (query.codePointCount(0, query.length()) > MAX_QUERY_LENGTH) {
            return new Outcome(Status.INVALID, List.of(), "搜索表达式不能超过 64 个字符。");
        }
        Pattern pattern;
        try {
            pattern = Pattern.compile(query, Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
        } catch (PatternSyntaxException ex) {
            return new Outcome(Status.INVALID, List.of(), "正则表达式无效：" + ex.getDescription());
        }
        TreeSet<String> hits = new TreeSet<>();
        for (String id : snapshot.itemIds()) {
            String bare = id.contains(":") ? id.substring(id.indexOf(':') + 1) : id;
            if (pattern.matcher(snapshot.zhName(id)).find()
                    || pattern.matcher(snapshot.enName(id)).find()
                    || pattern.matcher(id).find()
                    || pattern.matcher(bare).find()) {
                hits.add(id);
                continue;
            }
            for (String alias : aliases.getOrDefault(id, Set.of())) {
                if (pattern.matcher(alias).find()) {
                    hits.add(id);
                    break;
                }
            }
        }
        return new Outcome(Status.OK, List.copyOf(hits), "");
    }

    public enum Status { OK, INVALID, TIMEOUT, ERROR }

    public record Outcome(Status status, List<String> itemIds, String message) {
        public Outcome {
            itemIds = List.copyOf(itemIds);
        }
    }
}
