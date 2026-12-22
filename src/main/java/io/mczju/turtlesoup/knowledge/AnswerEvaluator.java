package io.mczju.turtlesoup.knowledge;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.util.Objects;

/**
 * Deterministic evaluation and rendering of a compiled leaf predicate.
 */
public final class AnswerEvaluator {
    private AnswerEvaluator() {
    }

    public enum Answer {
        YES("是"), NO("不是"), UNAVAILABLE("无法回答");

        private final String chinese;

        Answer(String chinese) {
            this.chinese = chinese;
        }

        public String chinese() {
            return chinese;
        }
    }

    public static Answer evaluate(KnowledgeSnapshot snapshot, String itemId, JsonObject leaf,
                                  Integer number, String ingredientId) {
        String type = leaf.get("type").getAsString();
        return switch (type) {
            case "boolean", "location", "process" -> {
                Boolean value = snapshot.booleanFact(itemId, leaf.get("key").getAsString());
                yield value == null ? Answer.UNAVAILABLE : (value ? Answer.YES : Answer.NO);
            }
            case "number" -> evaluateNumber(snapshot, itemId, leaf, number);
            case "attribute" -> evaluateAttribute(snapshot, itemId, leaf);
            case "harvest" -> evaluateHarvest(snapshot, itemId, leaf);
            case "ingredient" -> {
                if (ingredientId == null || ingredientId.isBlank()) {
                    throw new IllegalArgumentException("原料题需要先选择物品 X");
                }
                if (!snapshot.hasItem(ingredientId)) {
                    throw new IllegalArgumentException("原料不在生存可遇见池: " + ingredientId);
                }
                yield snapshot.reverseRecipeContains(leaf.get("process").getAsString(), ingredientId, itemId)
                        ? Answer.YES : Answer.NO;
            }
            case "version" -> evaluateVersion(snapshot, itemId, leaf);
            default -> throw new IllegalArgumentException("未知叶子谓词类型: " + type);
        };
    }

    private static Answer evaluateNumber(KnowledgeSnapshot snapshot, String itemId, JsonObject leaf, Integer number) {
        if (number == null) throw new IllegalArgumentException("数值题需要先输入整数");
        Integer actual = snapshot.numberFact(itemId, leaf.get("metric").getAsString());
        if (actual == null) return Answer.UNAVAILABLE;
        int cmp = Integer.compare(actual, number);
        boolean result = switch (leaf.get("op").getAsString()) {
            case "eq" -> cmp == 0;
            case "lt" -> cmp < 0;
            case "gt" -> cmp > 0;
            default -> throw new IllegalArgumentException("未知数值比较符");
        };
        return result ? Answer.YES : Answer.NO;
    }

    private static Answer evaluateAttribute(KnowledgeSnapshot snapshot, String itemId, JsonObject leaf) {
        Object actual = snapshot.attributeFact(itemId, leaf.get("metric").getAsString());
        if (actual == null) return Answer.UNAVAILABLE;
        JsonElement expectedElement = leaf.get("value");
        boolean matches = expectedElement.isJsonPrimitive() && expectedElement.getAsJsonPrimitive().isBoolean()
                ? Objects.equals(actual, expectedElement.getAsBoolean())
                : Objects.equals(String.valueOf(actual), expectedElement.getAsString());
        return matches ? Answer.YES : Answer.NO;
    }

    private static Answer evaluateHarvest(KnowledgeSnapshot snapshot, String itemId, JsonObject leaf) {
        if (!snapshot.hasBlockForm(itemId)) return Answer.UNAVAILABLE;
        String mode = leaf.get("mode").getAsString();
        String tool = leaf.get("tool").getAsString();
        JsonObject byTool = snapshot.harvest().getAsJsonObject(mode);
        if (byTool == null || !byTool.has(tool)) return Answer.NO;
        JsonArray list = byTool.getAsJsonArray(tool);
        for (JsonElement e : list) {
            if (e.getAsString().equals(itemId)) return Answer.YES;
        }
        return Answer.NO;
    }

    private static Answer evaluateVersion(KnowledgeSnapshot snapshot, String itemId, JsonObject leaf) {
        String comparison = leaf.has("comparison") ? leaf.get("comparison").getAsString() : "equal";
        int cmp = compareVersions(snapshot.firstVersion(itemId), leaf.get("value").getAsString());
        boolean result = switch (comparison) {
            case "before" -> cmp < 0;
            case "equal" -> cmp == 0;
            case "after" -> cmp > 0;
            default -> throw new IllegalArgumentException("未知版本比较方式: " + comparison);
        };
        return result ? Answer.YES : Answer.NO;
    }

    /** Compare dotted Minecraft release-family names semantically (1.9 &lt; 1.10 &lt; 26.2). */
    public static int compareVersions(String left, String right) {
        String[] a = left.split("\\.");
        String[] b = right.split("\\.");
        int length = Math.max(a.length, b.length);
        for (int i = 0; i < length; i++) {
            int x = i < a.length ? parsePart(a[i]) : 0;
            int y = i < b.length ? parsePart(b[i]) : 0;
            if (x != y) return Integer.compare(x, y);
        }
        return 0;
    }

    private static int parsePart(String part) {
        try {
            return Integer.parseInt(part);
        } catch (NumberFormatException ex) {
            throw new IllegalArgumentException("非法版本族: " + part, ex);
        }
    }

    public static String renderQuestion(KnowledgeSnapshot snapshot, JsonObject leaf, Integer number, String ingredientId) {
        String template;
        if (leaf.has("question")) template = leaf.get("question").getAsString();
        else if (leaf.has("questionTemplate")) template = leaf.get("questionTemplate").getAsString();
        else template = leaf.get("label").getAsString();
        if (number != null) template = template.replace("〔数值〕", Integer.toString(number));
        if (ingredientId != null) {
            if (!snapshot.hasItem(ingredientId)) throw new IllegalArgumentException("unknown ingredient: " + ingredientId);
            template = template.replace("〔X〕", snapshot.zhName(ingredientId));
        }
        return template;
    }
}
