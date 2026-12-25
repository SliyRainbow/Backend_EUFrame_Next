package com.eypasoft.euframe.user.theme.application.port.out;

import com.eypasoft.euframe.user.theme.domain.UserTheme;

import java.util.Optional;

/** 每人至多一份主题的存取。 */
public interface ThemePersistencePort {

    /** 这个人的主题；没有、或存下的设置已经读不懂（格式升级落下的旧行）时为空。 */
    Optional<UserTheme> find(long userId);

    /** 有则整份替换，无则新建。 */
    UserTheme save(UserTheme theme);

    /** 删掉这个人的主题；本来就没有也算成功。 */
    void delete(long userId);
}
