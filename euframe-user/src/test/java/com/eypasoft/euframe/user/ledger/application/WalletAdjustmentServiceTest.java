package com.eypasoft.euframe.user.ledger.application;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.user.ledger.application.port.out.WalletPersistencePort;
import com.eypasoft.euframe.user.ledger.domain.WalletBalance;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Exercise the use-case protocol as well as the independent money value object. */
class WalletAdjustmentServiceTest {
    private final WalletPersistencePort storage = mock(WalletPersistencePort.class);
    private final UserWalletService service = new UserWalletService(storage);

    @BeforeEach
    void existingAccount() {
        when(storage.lockForUpdate(42L)).thenReturn(Optional.of(new WalletBalance(new BigDecimal("10.00"), 5)));
    }

    @Test
    void balanceOnlyAdjustmentDoesNotTreatOmittedPointsAsAPreviousRequest() {
        var result = service.adjustTo(42L, new BigDecimal("12.00"), null, "ADMIN_WALLET:first", 1L, "review");
        assertThat(result.balance()).isEqualByComparingTo("12.00");
        assertThat(result.points()).isEqualTo(5);
        verify(storage).save(42L, result);
    }

    @Test
    void pointsOnlyAdjustmentKeepsTheMoneyBalance() {
        var result = service.adjustTo(42L, null, 8L, "ADMIN_WALLET:second", 1L, "review");
        assertThat(result.balance()).isEqualByComparingTo("10.00");
        assertThat(result.points()).isEqualTo(8);
        verify(storage).save(42L, result);
    }

    @Test
    void requestWithNoAdjustmentIsRejectedAtTheUseCaseBoundary() {
        assertThatThrownBy(() -> service.adjustTo(42L, null, null, "ADMIN_WALLET:empty", 1L, "review"))
                .isInstanceOf(BusinessException.class);
        verify(storage, never()).save(anyLong(), any());
    }
}
