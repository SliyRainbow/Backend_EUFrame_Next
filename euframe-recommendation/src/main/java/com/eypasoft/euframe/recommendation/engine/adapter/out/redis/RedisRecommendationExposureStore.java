package com.eypasoft.euframe.recommendation.engine.adapter.out.redis;

import com.eypasoft.euframe.content.application.query.ContentScope;
import com.eypasoft.euframe.recommendation.engine.application.port.out.RecommendationExposureStore;
import com.eypasoft.euframe.recommendation.engine.domain.RecallChannel;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Repository;

import java.time.LocalDate;
import java.util.List;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;

/** 曝光与点击原子去重，点击归因使用首次真实曝光时的推荐理由。 */
@Repository
public class RedisRecommendationExposureStore implements RecommendationExposureStore {
    private static final DefaultRedisScript<String> RECORD = new DefaultRedisScript<>("""
            local receipts = {}
            for i = 2, #ARGV, 2 do
                local id = ARGV[i]
                local reason = redis.call('HGET', KEYS[1], id .. ':reason')
                local impression = 0
                if not reason and redis.call('HLEN', KEYS[1]) < 2000 then
                    reason = ARGV[i + 1]
                    redis.call('HSET', KEYS[1], id .. ':reason', reason)
                    impression = 1
                end
                if reason then
                    local click = 0
                    if ARGV[1] == '1' then click = redis.call('HSETNX', KEYS[1], id .. ':clicked', '1') end
                    table.insert(receipts, id .. '|' .. impression .. '|' .. click .. '|' .. reason)
                end
            end
            redis.call('EXPIRE', KEYS[1], 172800)
            return table.concat(receipts, '\\n')
            """, String.class);
    private final StringRedisTemplate redis;

    public RedisRecommendationExposureStore(StringRedisTemplate redis) { this.redis = redis; }

    @Override
    public Map<Long, Receipt> record(long userId, ContentScope scope, LocalDate day, Map<Long, RecallChannel> articles, boolean clicked) {
        if (articles.isEmpty()) return Map.of();
        String type = scope.type() == null ? "HOME" : scope.type().name();
        String key = "euframe:cache:v1:recommendation:visible:" + day + ':' + type + ':' + userId;
        List<String> arguments = new ArrayList<>();
        arguments.add(clicked ? "1" : "0");
        articles.forEach((id, reason) -> {
            arguments.add(Long.toString(id));
            arguments.add(reason.name());
        });
        String recorded = redis.execute(RECORD, List.of(key), arguments.toArray());
        if (recorded == null || recorded.isEmpty()) return Map.of();
        Map<Long, Receipt> receipts = new LinkedHashMap<>();
        for (String line : recorded.split("\n")) {
            String[] fields = line.split("\\|", -1);
            receipts.put(Long.parseLong(fields[0]), new Receipt("1".equals(fields[1]), "1".equals(fields[2]), RecallChannel.valueOf(fields[3])));
        }
        return Map.copyOf(receipts);
    }
}
