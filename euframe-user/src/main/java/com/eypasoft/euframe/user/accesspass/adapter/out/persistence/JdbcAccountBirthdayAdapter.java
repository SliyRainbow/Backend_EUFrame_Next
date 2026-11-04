package com.eypasoft.euframe.user.accesspass.adapter.out.persistence;

import com.eypasoft.euframe.user.accesspass.application.port.out.AccountBirthdayPort;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;

import java.sql.Date;
import java.time.LocalDate;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * 买家资料里的生日，按主键读 {@code identity.user_account.birthday}。
 *
 * <p>同一个模块里跨子域的只读：账号归 identity，这里只要生日这一列做年龄判定。只读这一列、不经 identity 的应用层，
 * 是不想为了一个年龄判定，让通行证依赖整份资料（含其他隐私字段）的读取接口。</p>
 */
@Component
class JdbcAccountBirthdayAdapter implements AccountBirthdayPort {

    private static final String BIRTHDAY_SQL = "SELECT birthday FROM identity.user_account WHERE id = :userId";

    private final NamedParameterJdbcTemplate jdbc;

    JdbcAccountBirthdayAdapter(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Optional<LocalDate> birthdayOf(long userId) {
        return jdbc.query(BIRTHDAY_SQL, Map.of("userId", userId), (rs, rowNum) -> rs.getDate("birthday"))
                .stream().filter(Objects::nonNull).findFirst().map(Date::toLocalDate);
    }
}
