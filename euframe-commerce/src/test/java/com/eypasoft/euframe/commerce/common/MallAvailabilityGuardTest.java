package com.eypasoft.euframe.commerce.common;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.service.RuntimeSettingsProvider;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class MallAvailabilityGuardTest {

    @Test
    void requireEnabledAllowsWhenMallIsEnabled() {
        RuntimeSettingsProvider settings = mock(RuntimeSettingsProvider.class);
        when(settings.mallEnabled()).thenReturn(true);

        assertThatCode(() -> MallAvailabilityGuard.requireEnabled(settings)).doesNotThrowAnyException();
    }

    @Test
    void requireEnabledThrows403WhenMallIsDisabled() {
        RuntimeSettingsProvider settings = mock(RuntimeSettingsProvider.class);
        when(settings.mallEnabled()).thenReturn(false);

        assertThatThrownBy(() -> MallAvailabilityGuard.requireEnabled(settings))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> {
                    BusinessException business = (BusinessException) ex;
                    assertThat(business.getStatus()).isEqualTo(403);
                    assertThat(business.getMessageKey()).isEqualTo("commerce.mall_disabled");
                    assertThat(business.getMessage()).isEqualTo("商城暂未开放");
                });
    }
}
