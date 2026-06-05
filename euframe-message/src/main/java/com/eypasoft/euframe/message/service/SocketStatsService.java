package com.eypasoft.euframe.message.service;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.TimeUnit;

/**
 * 视频房间实时在线人数统计。
 *
 * 架构（v2 - 重写）：
 *
 * 之前用 Hash<uid, count> + Hash.size 算人数，在生产中暴露多个问题：
 *   - 每个 SUBSCRIBE +1，依赖 UNSUBSCRIBE / DISCONNECT 精确 -1。但浏览器关 tab、
 *     网络掉线、watch(authToken) 重连等场景下事件丢失或顺序乱，counter 越积越高
 *   - DISCONNECT 只 -1（注释自己说"严谨处理需要知道该 sid 贡献了多少个 sub"）
 *   - 用户用 watch(authToken) 重连时新旧 sid 并存，hash 字段累计
 *
 * 新方案：每个房间一个 Redis Set，元素是 "sid|uid"。
 *   - SUBSCRIBE → SADD（幂等：同 sid 重复订阅不会 +N）
 *   - UNSUBSCRIBE → SREM 这一项
 *   - DISCONNECT → 通过 session 反向索引找到该 sid 的所有项，全部 SREM
 *   - 计数 = 提取所有元素的 uid 部分去重，size 即在线人数
 *
 * 优点：
 *   - SADD 重复无副作用：counter 永远不会"飘"
 *   - DISCONNECT 一次性清干净 sid 的所有订阅，不依赖前端配合
 *   - 同 uid 多 sid（多 tab）只算 1 人——产品需求决定
 *
 * 数据：
 *   ROOM_PREFIX + rid                 → Set<"sid|uid">                    当前订阅
 *   SESSION_LOC_PREFIX + sid          → Set<"subId|sid|uid|rid">          session 反向索引
 */
@Service
public class SocketStatsService {

    @Autowired
    private StringRedisTemplate redisTemplate;

    private static final String ROOM_PREFIX = "video:room:";
    private static final String SESSION_LOC_PREFIX = "session:loc:";

    /** 进入房间。重复调用幂等（Set.add 自动去重） */
    public void handleJoin(String rid, String sid, String subId, String uid) {
        String entry = sid + "|" + uid;
        redisTemplate.opsForSet().add(ROOM_PREFIX + rid, entry);
        redisTemplate.expire(ROOM_PREFIX + rid, 48, TimeUnit.HOURS);

        // 反向索引：让 DISCONNECT 能精确找到该 sid 的所有订阅
        redisTemplate.opsForSet().add(SESSION_LOC_PREFIX + sid, subId + "|" + entry + "|" + rid);
        redisTemplate.expire(SESSION_LOC_PREFIX + sid, 24, TimeUnit.HOURS);
    }

    /** 正常退订：仅清这一个 sub 对应的 entry */
    public String handleLeave(String sid, String subId) {
        Set<String> sessionEntries = redisTemplate.opsForSet().members(SESSION_LOC_PREFIX + sid);
        if (sessionEntries == null || sessionEntries.isEmpty()) return null;

        String matched = null;
        for (String item : sessionEntries) {
            // item 形如 subId|sid|uid|rid
            if (item.startsWith(subId + "|")) {
                matched = item;
                break;
            }
        }
        if (matched == null) return null;

        String[] parts = matched.split("\\|");
        if (parts.length < 4) return null;
        String entrySid = parts[1];
        String entryUid = parts[2];
        String rid = parts[3];

        redisTemplate.opsForSet().remove(ROOM_PREFIX + rid, entrySid + "|" + entryUid);
        redisTemplate.opsForSet().remove(SESSION_LOC_PREFIX + sid, matched);
        return rid;
    }

    /** 异常断连保底：清这个 sid 的所有订阅，返回所有受影响的房间 id */
    public Set<String> handleDisconnect(String sid) {
        Set<String> sessionEntries = redisTemplate.opsForSet().members(SESSION_LOC_PREFIX + sid);
        if (sessionEntries == null || sessionEntries.isEmpty()) return Set.of();

        Set<String> affectedRooms = new HashSet<>();
        for (String item : sessionEntries) {
            String[] parts = item.split("\\|");
            if (parts.length < 4) continue;
            String entrySid = parts[1];
            String entryUid = parts[2];
            String rid = parts[3];
            redisTemplate.opsForSet().remove(ROOM_PREFIX + rid, entrySid + "|" + entryUid);
            affectedRooms.add(rid);
        }
        redisTemplate.delete(SESSION_LOC_PREFIX + sid);
        return affectedRooms;
    }

    /**
     * 房间在线人数 = 不同 uid 的数量。
     * 同一 uid 多 sid（多 tab、watch(authToken) 重连过渡）只算 1 人。
     */
    public int getOnlineCount(String rid) {
        Set<String> entries = redisTemplate.opsForSet().members(ROOM_PREFIX + rid);
        if (entries == null || entries.isEmpty()) return 0;
        Set<String> uids = new HashSet<>();
        for (String e : entries) {
            String[] parts = e.split("\\|", 2);
            if (parts.length == 2) uids.add(parts[1]);
        }
        return uids.size();
    }

    /** 强制清空指定房间。运维 / 调试用。 */
    public void forcePurgeRoom(String rid) {
        redisTemplate.delete(ROOM_PREFIX + rid);
    }

    /** 调试：列出所有房间 key */
    public Set<String> listAllRoomKeys() {
        Set<String> keys = redisTemplate.keys(ROOM_PREFIX + "*");
        return keys != null ? keys : Set.of();
    }
}
