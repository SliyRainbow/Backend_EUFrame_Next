-- Keys share one hash slot; Base64URL identifiers cannot contain the | separator.
local prefix = KEYS[1]
local action = ARGV[1]
local lease = tonumber(ARGV[2])
local time = redis.call('TIME')
local now = tonumber(time[1]) * 1000 + math.floor(tonumber(time[2]) / 1000)
local expires = now + lease
local function roomKey(room) return prefix .. 'room:' .. room end
local function userKey(room, user) return prefix .. 'user:' .. room .. ':' .. user end
local function sessionKey(session) return prefix .. 'session:' .. session end
local function split(value) return string.match(value, '^([^|]+)|([^|]+)$') end
local function trimRoom(room)
    local stale = redis.call('ZRANGEBYSCORE', roomKey(room), '-inf', now, 'LIMIT', 0, 256)
    if #stale > 0 then redis.call('ZREM', roomKey(room), unpack(stale)) end
end

local function remove(room, session, sub, user)
    local members = userKey(room, user)
    redis.call('ZREM', members, session .. '|' .. sub)
    redis.call('ZREMRANGEBYSCORE', members, '-inf', now)
    local latest = redis.call('ZREVRANGE', members, 0, 0, 'WITHSCORES')
    if #latest == 0 then
        redis.call('ZREM', roomKey(room), user)
        redis.call('DEL', members)
    else
        redis.call('ZADD', roomKey(room), latest[2], user)
    end
end

local function join(room, session, sub, user, renewing)
    if redis.call('EXISTS', prefix .. 'closed:' .. session) == 1 then return false end
    local locator = sessionKey(session)
    local value = room .. '|' .. user
    local old = redis.call('HGET', locator, sub)
    local purged = prefix .. 'purged:' .. session .. ':' .. sub
    if renewing and (redis.call('EXISTS', purged) == 1 or (old and old ~= value)) then return false end
    if not renewing then redis.call('DEL', purged) end
    if old and old ~= value then
        local oldRoom, oldUser = split(old)
        remove(oldRoom, session, sub, oldUser)
    end
    redis.call('HSET', locator, sub, value)
    redis.call('PEXPIRE', locator, lease * 2)
    local members = userKey(room, user)
    redis.call('ZADD', members, expires, session .. '|' .. sub)
    redis.call('ZREMRANGEBYSCORE', members, '-inf', now)
    redis.call('PEXPIRE', members, lease * 2)
    local latest = redis.call('ZREVRANGE', members, 0, 0, 'WITHSCORES')
    redis.call('ZADD', roomKey(room), latest[2], user)
    redis.call('PEXPIRE', roomKey(room), lease * 2)
    trimRoom(room)
    return true
end

if action == 'join' then
    if join(ARGV[3], ARGV[4], ARGV[5], ARGV[6], false) then return {1} end
    return {}
elseif action == 'renew' then
    local rejected = {}
    for i = 3, #ARGV, 4 do
        if not join(ARGV[i], ARGV[i + 1], ARGV[i + 2], ARGV[i + 3], true) then
            rejected[#rejected + 1] = (i - 3) / 4
        end
    end
    return rejected
elseif action == 'leave' then
    local locator = sessionKey(ARGV[3])
    local old = redis.call('HGET', locator, ARGV[4])
    if not old and ARGV[5] and ARGV[6] then old = ARGV[5] .. '|' .. ARGV[6] end
    if not old then return {} end
    local room, user = split(old)
    remove(room, ARGV[3], ARGV[4], user)
    redis.call('HDEL', locator, ARGV[4])
    redis.call('SET', prefix .. 'purged:' .. ARGV[3] .. ':' .. ARGV[4], '1', 'PX', lease * 2)
    return {room}
elseif action == 'disconnect' then
    local session = ARGV[3]
    local entries = redis.call('HGETALL', sessionKey(session))
    local rooms = {}
    for i = 1, #entries, 2 do
        local room, user = split(entries[i + 1])
        remove(room, session, entries[i], user)
        rooms[#rooms + 1] = room
    end
    -- The owning node can still remove members after the reverse index expires.
    for i = 4, #ARGV, 4 do
        remove(ARGV[i], session, ARGV[i + 2], ARGV[i + 3])
        rooms[#rooms + 1] = ARGV[i]
    end
    redis.call('DEL', sessionKey(session))
    redis.call('SET', prefix .. 'closed:' .. session, '1', 'PX', lease * 2)
    return rooms
elseif action == 'count' then
    trimRoom(ARGV[3])
    return {redis.call('ZCOUNT', roomKey(ARGV[3]), '(' .. now, '+inf')}
elseif action == 'countBatch' then
    local counts = {}
    for i = 3, #ARGV do
        trimRoom(ARGV[i])
        counts[#counts + 1] = redis.call('ZCOUNT', roomKey(ARGV[i]), '(' .. now, '+inf')
    end
    return counts
elseif action == 'purge' then
    local room = ARGV[3]
    for _, user in ipairs(redis.call('ZRANGE', roomKey(room), 0, -1)) do
        local members = userKey(room, user)
        for _, member in ipairs(redis.call('ZRANGE', members, 0, -1)) do
            local session, sub = split(member)
            redis.call('HDEL', sessionKey(session), sub)
            redis.call('SET', prefix .. 'purged:' .. session .. ':' .. sub, '1', 'PX', lease * 2)
        end
        redis.call('DEL', members)
    end
    redis.call('DEL', roomKey(room))
    return {}
end
return redis.error_reply('Unknown presence action')
