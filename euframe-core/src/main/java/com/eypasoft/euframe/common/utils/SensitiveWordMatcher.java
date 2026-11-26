package com.eypasoft.euframe.common.utils;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.service.RuntimeSettingsProvider;

import java.text.Normalizer;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.Set;

/**
 * 基于 Aho-Corasick 自动机的不可变敏感词匹配器。
 *
 * <p>构建期对词表执行 NFKC 兼容分解归一与 Unicode 小写折叠，并编译失败指针；
 * 匹配期对输入文本做单趟 O(N) 扫描，同时检测「连续归一化字符流」与「剔除空白/标点/零宽字符后的紧凑字符流」，
 * 以兼顾精确短语匹配与抗插符绕过能力。</p>
 */
public final class SensitiveWordMatcher {

    /** 空词表实例：不做任何分配，直接放行。 */
    public static final SensitiveWordMatcher EMPTY = new SensitiveWordMatcher(List.of(), List.of());

    private static final String BLOCKED_CODE = "content.sensitive_word_blocked";

    private final List<Node> exactTrie;
    private final List<Node> compactTrie;

    private SensitiveWordMatcher(List<Node> exactTrie, List<Node> compactTrie) {
        this.exactTrie = exactTrie;
        this.compactTrie = compactTrie;
    }

    /**
     * 空安全获取运行时敏感词匹配器，兼容测试桩未配置返回值的情形。
     */
    public static SensitiveWordMatcher of(RuntimeSettingsProvider settings) {
        if (settings == null) {
            return EMPTY;
        }
        SensitiveWordMatcher matcher = settings.sensitiveWordMatcher();
        return matcher == null ? EMPTY : matcher;
    }

    /**
     * 解析配置文本（支持英文逗号、中文逗号或换行分隔）并编译不可变自动机。
     */
    public static SensitiveWordMatcher compile(String rawConfig) {
        if (rawConfig == null || rawConfig.isBlank()) {
            return EMPTY;
        }
        Set<int[]> exactPatterns = new LinkedHashSet<>();
        Set<int[]> compactPatterns = new LinkedHashSet<>();
        String[] tokens = rawConfig.split("[,，\\r\\n]+");
        for (String token : tokens) {
            String trimmed = token.strip();
            if (trimmed.isEmpty()) {
                continue;
            }
            int[] exact = normalizeCodePoints(trimmed, false);
            if (exact.length > 0) {
                exactPatterns.add(exact);
            }
            int[] compact = normalizeCodePoints(trimmed, true);
            if (compact.length >= 2) {
                compactPatterns.add(compact);
            }
        }
        if (exactPatterns.isEmpty() && compactPatterns.isEmpty()) {
            return EMPTY;
        }
        return new SensitiveWordMatcher(buildAutomaton(exactPatterns), buildAutomaton(compactPatterns));
    }

    public boolean isEmpty() {
        return exactTrie.isEmpty() && compactTrie.isEmpty();
    }

    /**
     * 判断文本是否命中任一敏感词。
     */
    public boolean containsSensitiveWord(String text) {
        if (isEmpty() || text == null || text.isBlank()) {
            return false;
        }
        String nfkc = Normalizer.normalize(text, Normalizer.Form.NFKC);
        int exactState = 0;
        int compactState = 0;
        boolean checkExact = !exactTrie.isEmpty();
        boolean checkCompact = !compactTrie.isEmpty();

        for (int offset = 0; offset < nfkc.length(); ) {
            int rawCp = nfkc.codePointAt(offset);
            offset += Character.charCount(rawCp);
            if (isIgnoredFormatChar(rawCp)) {
                continue;
            }
            int cp = Character.toLowerCase(rawCp);
            if (checkExact) {
                exactState = step(exactTrie, exactState, cp);
                if (exactTrie.get(exactState).terminal) {
                    return true;
                }
            }
            if (checkCompact && isWordCodePoint(cp)) {
                compactState = step(compactTrie, compactState, cp);
                if (compactTrie.get(compactState).terminal) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * 校验单个字段不包含敏感词，命中时抛出标准 400 业务异常。
     */
    public void requireClean(String text, String fieldLabel) {
        if (containsSensitiveWord(text)) {
            String prefix = (fieldLabel == null || fieldLabel.isBlank()) ? "提交内容" : fieldLabel;
            throw new BusinessException(400, BLOCKED_CODE, prefix + "包含敏感词，请修改后重试");
        }
    }

    /**
     * 批量校验一组文本片段不包含敏感词。
     */
    public void requireAllClean(Collection<String> texts, String fieldLabel) {
        if (isEmpty() || texts == null || texts.isEmpty()) {
            return;
        }
        for (String text : texts) {
            requireClean(text, fieldLabel);
        }
    }

    private static int step(List<Node> trie, int state, int codePoint) {
        int current = state;
        while (current != 0 && !trie.get(current).next.containsKey(codePoint)) {
            current = trie.get(current).fail;
        }
        Integer target = trie.get(current).next.get(codePoint);
        return target == null ? 0 : target;
    }

    private static int[] normalizeCodePoints(String input, boolean wordCharsOnly) {
        String nfkc = Normalizer.normalize(input, Normalizer.Form.NFKC);
        int[] buffer = new int[nfkc.codePointCount(0, nfkc.length())];
        int count = 0;
        for (int offset = 0; offset < nfkc.length(); ) {
            int rawCp = nfkc.codePointAt(offset);
            offset += Character.charCount(rawCp);
            if (isIgnoredFormatChar(rawCp)) {
                continue;
            }
            int cp = Character.toLowerCase(rawCp);
            if (wordCharsOnly && !isWordCodePoint(cp)) {
                continue;
            }
            buffer[count++] = cp;
        }
        int[] result = new int[count];
        System.arraycopy(buffer, 0, result, 0, count);
        return result;
    }

    private static boolean isIgnoredFormatChar(int cp) {
        int type = Character.getType(cp);
        return type == Character.FORMAT || type == Character.CONTROL && !Character.isWhitespace(cp);
    }

    private static boolean isWordCodePoint(int cp) {
        return Character.isLetterOrDigit(cp);
    }

    private static List<Node> buildAutomaton(Set<int[]> patterns) {
        if (patterns.isEmpty()) {
            return List.of();
        }
        List<MutableNode> nodes = new ArrayList<>();
        nodes.add(new MutableNode());
        for (int[] pattern : patterns) {
            int state = 0;
            for (int cp : pattern) {
                Integer next = nodes.get(state).next.get(cp);
                if (next == null) {
                    next = nodes.size();
                    nodes.add(new MutableNode());
                    nodes.get(state).next.put(cp, next);
                }
                state = next;
            }
            nodes.get(state).terminal = true;
        }

        Queue<Integer> queue = new ArrayDeque<>();
        for (Integer child : nodes.getFirst().next.values()) {
            nodes.get(child).fail = 0;
            queue.add(child);
        }
        while (!queue.isEmpty()) {
            int u = queue.poll();
            MutableNode current = nodes.get(u);
            for (Map.Entry<Integer, Integer> entry : current.next.entrySet()) {
                int cp = entry.getKey();
                int v = entry.getValue();
                int f = current.fail;
                while (f != 0 && !nodes.get(f).next.containsKey(cp)) {
                    f = nodes.get(f).fail;
                }
                Integer fallback = nodes.get(f).next.get(cp);
                int failTarget = (fallback != null && fallback != v) ? fallback : 0;
                nodes.get(v).fail = failTarget;
                if (nodes.get(failTarget).terminal) {
                    nodes.get(v).terminal = true;
                }
                queue.add(v);
            }
        }

        List<Node> frozen = new ArrayList<>(nodes.size());
        for (MutableNode node : nodes) {
            frozen.add(new Node(Map.copyOf(node.next), node.fail, node.terminal));
        }
        return List.copyOf(frozen);
    }

    private static final class MutableNode {
        final Map<Integer, Integer> next = new HashMap<>();
        int fail;
        boolean terminal;
    }

    private record Node(Map<Integer, Integer> next, int fail, boolean terminal) {
    }
}
