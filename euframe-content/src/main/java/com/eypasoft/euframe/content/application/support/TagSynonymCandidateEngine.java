package com.eypasoft.euframe.content.application.support;

import com.eypasoft.euframe.content.application.port.out.ContentTagPort.TagCoOccurrence;
import com.eypasoft.euframe.content.application.port.out.ContentTagPort.TagPairKey;
import com.eypasoft.euframe.content.api.query.ContentTagView.AliasCandidate;
import com.eypasoft.euframe.content.api.query.ContentTagView.TagSummary;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 多信号标签同义词候选挖掘算法引擎（程序算法推荐 + 人工审核确认闭环）。
 *
 * <p>综合四路互补特征识别同义标签候选，并在进入人工队列前剔除数字世代冲突（如 {@code G4} 与 {@code G5}）与已排除对：</p>
 * <ul>
 *   <li>{@code LEXICAL_NORMALIZED}：去除空白、连字符、撇号与大小写差异后的词形骨架等价（如 {@code Ren'Py} 与 {@code RenPy}）；</li>
 *   <li>{@code DOMAIN_LEXICON}：社区中英译名、角色简称及媒介通用术语种子词表命中（如 {@code 暮光闪闪 / 紫悦 / TS / Twilight Sparkle}）；</li>
 *   <li>{@code NAME_SIMILARITY}：敬称后缀剥离或高阈值字符二元组 Dice 相似度（预先 {@code O(N)} 构建词形特征向量，避免双重循环重复分配）；</li>
 *   <li>{@code BILINGUAL_CO_OCCURRENCE}：中英双语标签在多部同人作品中高频成对共现（高 Overlap 与 Jaccard 耦合度）。</li>
 * </ul>
 */
public final class TagSynonymCandidateEngine {
    public static final String REASON_LEXICAL = "LEXICAL_NORMALIZED";
    public static final String REASON_DOMAIN = "DOMAIN_LEXICON";
    public static final String REASON_SIMILARITY = "NAME_SIMILARITY";
    public static final String REASON_CO_OCCURRENCE = "BILINGUAL_CO_OCCURRENCE";

    private static final int SIMILARITY_SCAN_BOUND = 400;
    private static final Pattern SKELETON_STRIP = Pattern.compile("[\\s\\-_.'’·:：/\\\\()（）\\[\\]【】]+");
    private static final Pattern NUMBER_TOKEN = Pattern.compile("\\d+");
    private static final Pattern CJK_CHAR = Pattern.compile("[\\p{IsHan}]");
    private static final Pattern ASCII_LETTER = Pattern.compile("[A-Za-z]");
    private static final List<String> HONORIFIC_SUFFIXES = List.of("公主", "女王", "大王", "队长", "小姐", "引擎");

    private static final Map<String, Integer> DOMAIN_CLUSTER_INDEX = buildDomainClusters();

    private TagSynonymCandidateEngine() {
    }

    public static List<AliasCandidate> discover(
            List<TagSummary> canonicalPool,
            List<TagCoOccurrence> coOccurrences,
            Set<TagPairKey> exclusions,
            int limit
    ) {
        if (canonicalPool == null || canonicalPool.size() < 2 || limit <= 0) return List.of();
        Set<TagPairKey> safeExclusions = exclusions == null ? Set.of() : exclusions;

        Map<Long, TagSummary> byId = new LinkedHashMap<>(canonicalPool.size());
        Map<String, List<TagSummary>> bySkeleton = new LinkedHashMap<>();
        Map<Integer, List<TagSummary>> byCluster = new LinkedHashMap<>();

        for (TagSummary tag : canonicalPool) {
            byId.put(tag.id(), tag);
            String skeleton = normalizeSkeleton(tag.name());
            if (skeleton.length() >= 2) {
                bySkeleton.computeIfAbsent(skeleton, ignored -> new ArrayList<>()).add(tag);
            }
            Integer cluster = DOMAIN_CLUSTER_INDEX.get(skeleton);
            if (cluster != null) {
                byCluster.computeIfAbsent(cluster, ignored -> new ArrayList<>()).add(tag);
            }
        }

        Map<TagPairKey, Integer> sharedByPair = new HashMap<>();
        if (coOccurrences != null) {
            for (TagCoOccurrence item : coOccurrences) {
                if (item.tagLowId() < item.tagHighId()) {
                    sharedByPair.put(new TagPairKey(item.tagLowId(), item.tagHighId()), item.sharedArticles());
                }
            }
        }

        Map<TagPairKey, ScoredPair> candidates = new LinkedHashMap<>();

        // 1. 词形归一化骨架完全一致（O(N) 覆盖全量候选池，包含低频拼写变体标签）
        for (List<TagSummary> group : bySkeleton.values()) {
            if (group.size() < 2) continue;
            TagSummary anchor = pickCanonicalAnchor(group);
            for (TagSummary member : group) {
                if (member.id() == anchor.id()) continue;
                registerCandidate(candidates, safeExclusions, sharedByPair, member, anchor, REASON_LEXICAL, 96);
            }
        }

        // 2. 社区领域双语与简称知识簇匹配（O(N) 覆盖全量候选池）
        for (List<TagSummary> group : byCluster.values()) {
            if (group.size() < 2) continue;
            TagSummary anchor = pickCanonicalAnchor(group);
            for (TagSummary member : group) {
                if (member.id() == anchor.id()) continue;
                registerCandidate(candidates, safeExclusions, sharedByPair, member, anchor, REASON_DOMAIN, 94);
            }
        }

        // 3. 敬称后缀归一与字符二元组 Dice 相似：先 O(N) 预计算每个标签的特征结构，消除两两比对中的重复正则与集合分配
        int simBound = Math.min(canonicalPool.size(), SIMILARITY_SCAN_BOUND);
        List<TagFeatures> precomputed = new ArrayList<>(simBound);
        for (int index = 0; index < simBound; index++) {
            TagSummary tag = canonicalPool.get(index);
            String skeleton = normalizeSkeleton(tag.name());
            if (skeleton.length() < 2) continue;
            precomputed.add(new TagFeatures(
                    tag,
                    skeleton,
                    stripHonorific(skeleton),
                    extractNumbers(skeleton),
                    skeleton.length() >= 4 ? bigrams(skeleton) : Set.of()
            ));
        }

        for (int i = 0; i < precomputed.size(); i++) {
            TagFeatures first = precomputed.get(i);
            boolean firstStemmed = !first.stem().equals(first.skeleton());
            for (int j = i + 1; j < precomputed.size(); j++) {
                TagFeatures second = precomputed.get(j);
                TagPairKey key = TagPairKey.of(first.tag().id(), second.tag().id());
                if (candidates.containsKey(key) || safeExclusions.contains(key)) continue;
                if (hasConflictingNumbers(first.numbers(), second.numbers())) continue;

                boolean secondStemmed = !second.stem().equals(second.skeleton());
                if ((firstStemmed || secondStemmed)
                        && first.stem().length() >= 2
                        && first.stem().equals(second.stem())) {
                    orientAndRegister(candidates, safeExclusions, sharedByPair, first.tag(), second.tag(), REASON_SIMILARITY, 88);
                    continue;
                }

                if (!first.bigrams().isEmpty() && !second.bigrams().isEmpty()) {
                    double dice = bigramDice(first.skeleton(), second.skeleton(), first.bigrams(), second.bigrams());
                    if (dice >= 0.80) {
                        int confidence = Math.min(89, (int) Math.round(dice * 100));
                        orientAndRegister(candidates, safeExclusions, sharedByPair, first.tag(), second.tag(), REASON_SIMILARITY, confidence);
                    }
                }
            }
        }

        // 4. 双语标签高频成对共现挖掘（一中一英，且在小样本侧重叠率 >= 68%）
        if (coOccurrences != null) {
            for (TagCoOccurrence co : coOccurrences) {
                if (co.sharedArticles() < 2) continue;
                TagSummary left = byId.get(co.tagLowId());
                TagSummary right = byId.get(co.tagHighId());
                if (left == null || right == null) continue;
                TagPairKey key = new TagPairKey(co.tagLowId(), co.tagHighId());
                if (candidates.containsKey(key) || safeExclusions.contains(key)) continue;
                if (!isBilingualPair(left.name(), right.name())) continue;
                if (hasConflictingNumbers(extractNumbers(left.name()), extractNumbers(right.name()))) continue;

                int minUsage = Math.min(Math.max(1, left.usageCount()), Math.max(1, right.usageCount()));
                int maxUsage = Math.max(left.usageCount(), right.usageCount());
                double overlap = (double) co.sharedArticles() / minUsage;
                double jaccard = (double) co.sharedArticles() / Math.max(1, left.usageCount() + right.usageCount() - co.sharedArticles());
                if (overlap >= 0.68 && jaccard >= 0.35 && maxUsage <= minUsage * 4) {
                    int confidence = Math.min(87, 68 + (int) Math.round(jaccard * 20) + Math.min(5, co.sharedArticles()));
                    orientAndRegister(candidates, safeExclusions, sharedByPair, left, right, REASON_CO_OCCURRENCE, confidence);
                }
            }
        }

        return candidates.values().stream()
                .sorted(Comparator
                        .comparingInt(ScoredPair::confidence).reversed()
                        .thenComparing(Comparator.comparingInt(ScoredPair::combinedUsage).reversed())
                        .thenComparingLong(pair -> pair.canonical().id()))
                .limit(limit)
                .map(pair -> new AliasCandidate(
                        pair.alias(),
                        pair.canonical(),
                        pair.reasonCode(),
                        pair.confidence(),
                        pair.sharedArticles()
                ))
                .toList();
    }

    private static void orientAndRegister(
            Map<TagPairKey, ScoredPair> candidates,
            Set<TagPairKey> exclusions,
            Map<TagPairKey, Integer> sharedByPair,
            TagSummary first,
            TagSummary second,
            String reason,
            int confidence
    ) {
        TagSummary canonical = pickPreferredCanonical(first, second);
        TagSummary alias = canonical.id() == first.id() ? second : first;
        registerCandidate(candidates, exclusions, sharedByPair, alias, canonical, reason, confidence);
    }

    private static void registerCandidate(
            Map<TagPairKey, ScoredPair> candidates,
            Set<TagPairKey> exclusions,
            Map<TagPairKey, Integer> sharedByPair,
            TagSummary alias,
            TagSummary canonical,
            String reason,
            int confidence
    ) {
        TagPairKey key = TagPairKey.of(alias.id(), canonical.id());
        if (exclusions.contains(key)) return;
        int shared = sharedByPair.getOrDefault(key, 0);
        ScoredPair next = new ScoredPair(alias, canonical, reason, confidence, shared);
        candidates.merge(key, next, (existing, incoming) ->
                incoming.confidence() > existing.confidence() ? incoming : existing);
    }

    private static TagSummary pickCanonicalAnchor(List<TagSummary> group) {
        TagSummary best = group.getFirst();
        for (int i = 1; i < group.size(); i++) {
            best = pickPreferredCanonical(best, group.get(i));
        }
        return best;
    }

    private static TagSummary pickPreferredCanonical(TagSummary a, TagSummary b) {
        if (a.usageCount() != b.usageCount()) {
            return a.usageCount() > b.usageCount() ? a : b;
        }
        if (a.aliasCount() != b.aliasCount()) {
            return a.aliasCount() > b.aliasCount() ? a : b;
        }
        boolean aCjk = containsCjk(a.name());
        boolean bCjk = containsCjk(b.name());
        if (aCjk != bCjk) return aCjk ? a : b;
        if (a.name().length() != b.name().length()) {
            return a.name().length() > b.name().length() ? a : b;
        }
        return a.id() < b.id() ? a : b;
    }

    static String normalizeSkeleton(String raw) {
        if (raw == null) return "";
        return SKELETON_STRIP.matcher(raw.trim()).replaceAll("").toLowerCase(Locale.ROOT);
    }

    private static String stripHonorific(String skeleton) {
        for (String suffix : HONORIFIC_SUFFIXES) {
            if (skeleton.endsWith(suffix) && skeleton.length() > suffix.length() + 1) {
                return skeleton.substring(0, skeleton.length() - suffix.length());
            }
        }
        return skeleton;
    }

    private static boolean hasConflictingNumbers(List<String> numsA, List<String> numsB) {
        if (numsA.isEmpty() && numsB.isEmpty()) return false;
        return !numsA.equals(numsB);
    }

    private static List<String> extractNumbers(String text) {
        List<String> numbers = new ArrayList<>(2);
        Matcher matcher = NUMBER_TOKEN.matcher(text);
        while (matcher.find()) {
            numbers.add(matcher.group());
        }
        return numbers.isEmpty() ? List.of() : List.copyOf(numbers);
    }

    private static boolean isBilingualPair(String first, String second) {
        boolean firstCjk = containsCjk(first) && !containsAsciiLetter(first);
        boolean secondAscii = containsAsciiLetter(second) && !containsCjk(second);
        if (firstCjk && secondAscii) return true;
        boolean secondCjk = containsCjk(second) && !containsAsciiLetter(second);
        boolean firstAscii = containsAsciiLetter(first) && !containsCjk(first);
        return secondCjk && firstAscii;
    }

    private static boolean containsCjk(String value) {
        return CJK_CHAR.matcher(value).find();
    }

    private static boolean containsAsciiLetter(String value) {
        return ASCII_LETTER.matcher(value).find();
    }

    private static double bigramDice(String skelA, String skelB, Set<String> bigramsA, Set<String> bigramsB) {
        if (skelA.equals(skelB)) return 1.0;
        if (bigramsA.isEmpty() || bigramsB.isEmpty()) return 0.0;
        Set<String> smaller = bigramsA.size() <= bigramsB.size() ? bigramsA : bigramsB;
        Set<String> larger = smaller == bigramsA ? bigramsB : bigramsA;
        int intersection = 0;
        for (String gram : smaller) {
            if (larger.contains(gram)) intersection++;
        }
        return (2.0 * intersection) / (bigramsA.size() + bigramsB.size());
    }

    private static Set<String> bigrams(String text) {
        Set<String> set = new LinkedHashSet<>(text.length());
        for (int i = 0; i < text.length() - 1; i++) {
            set.add(text.substring(i, i + 2));
        }
        return Set.copyOf(set);
    }

    private static Map<String, Integer> buildDomainClusters() {
        List<List<String>> clusters = List.of(
                List.of("小马宝莉", "彩虹小马", "我的小马驹", "mylittlepony", "mlp", "mlpfim"),
                List.of("小马国女孩", "equestriagirls", "eqg"),
                List.of("暮光闪闪", "紫悦", "暮光", "twilightsparkle", "twilight", "ts"),
                List.of("云宝黛西", "云宝", "rainbowdash", "rd"),
                List.of("碧琪", "萍琪派", "萍琪", "pinkiepie", "pp"),
                List.of("珍奇", "瑞瑞", "rarity", "rr"),
                List.of("小蝶", "柔柔", "fluttershy", "fs"),
                List.of("苹果嘉儿", "阿杰", "苹果杰克", "applejack", "aj"),
                List.of("宇宙公主", "塞拉斯蒂娅", "塞拉斯蒂娅公主", "princesscelestia", "celestia"),
                List.of("月亮公主", "露娜公主", "露娜", "princessluna", "luna"),
                List.of("音韵公主", "韵律公主", "卡丹丝", "princesscadance", "cadance"),
                List.of("闪耀盔甲", "银甲闪闪", "shiningarmor"),
                List.of("斯派克", "穗龙", "spike"),
                List.of("余晖烁烁", "落日霞光", "sunsetshimmer"),
                List.of("星光熠熠", "starlightglimmer"),
                List.of("崔克茜", "特丽克西", "trixie"),
                List.of("无序", "discord"),
                List.of("天琴", "莱拉", "lyra", "lyraheartstrings"),
                List.of("糖糖", "bonbon", "sweetiedrops"),
                List.of("小呆", "小马达", "derpy", "derpyhooves"),
                List.of("奥塔维亚", "塔维", "octavia", "octaviamelody"),
                List.of("维尼尔", "电音琴", "vinylscratch", "djpon3"),
                List.of("虫茧女王", "chrysalis", "queenchrysalis"),
                List.of("幻形灵", "changeling"),
                List.of("苹果丽丽", "applebloom"),
                List.of("甜贝儿", "sweetiebelle"),
                List.of("醒目露露", "scootaloo"),
                List.of("可爱军团", "cutiemarkcrusaders", "cmc"),
                List.of("晴晴星探", "希悦", "sunnystarscout"),
                List.of("伊兹", "小艺", "izzymoonbow"),
                List.of("琪琪", "力力", "zippstorm"),
                List.of("皮皮", "翩翩", "pipppetals"),
                List.of("希契", "英奇", "hitchtrailblazer"),
                List.of("原声带", "游戏原声", "ost", "soundtrack"),
                List.of("视觉小说", "visualnovel", "galgame"),
                List.of("小马mv", "pmv", "ponymusicvideo")
        );
        Map<String, Integer> map = new HashMap<>();
        for (int index = 0; index < clusters.size(); index++) {
            for (String term : clusters.get(index)) {
                map.put(normalizeSkeleton(term), index);
            }
        }
        return Map.copyOf(map);
    }

    private record TagFeatures(
            TagSummary tag,
            String skeleton,
            String stem,
            List<String> numbers,
            Set<String> bigrams
    ) {
    }

    private record ScoredPair(
            TagSummary alias,
            TagSummary canonical,
            String reasonCode,
            int confidence,
            int sharedArticles
    ) {
        int combinedUsage() {
            return alias.usageCount() + canonical.usageCount();
        }
    }
}
