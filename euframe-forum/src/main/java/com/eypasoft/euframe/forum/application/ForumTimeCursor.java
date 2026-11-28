package com.eypasoft.euframe.forum.application;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.forum.application.port.out.ForumTopicPersistencePort.StreamCursor;

import java.time.Instant;
import java.time.format.DateTimeParseException;

/** 论坛时间游标保留数据库时间精度，仅接受当前版本。 */
final class ForumTimeCursor {
    private static final String PREFIX = "t2:";

    private ForumTimeCursor() { }

    static String encode(Instant time, long id) {
        return PREFIX + time + "_" + id;
    }

    static StreamCursor decode(String cursor) {
        if (cursor == null || cursor.isBlank()) return null;
        int split = cursor.lastIndexOf('_');
        if (split > PREFIX.length() && cursor.startsWith(PREFIX)) {
            try {
                long id = Long.parseLong(cursor.substring(split + 1));
                if (id <= 0) throw new NumberFormatException("Nonpositive cursor ID");
                Instant time = Instant.parse(cursor.substring(PREFIX.length(), split));
                return StreamCursor.byTime(time, id);
            } catch (NumberFormatException | DateTimeParseException exception) {
                throw new BusinessException(400, "无效的分页游标");
            }
        }
        throw new BusinessException(400, "无效的分页游标");
    }
}
