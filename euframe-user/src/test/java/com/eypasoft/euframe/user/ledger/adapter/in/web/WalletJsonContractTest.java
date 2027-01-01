package com.eypasoft.euframe.user.ledger.adapter.in.web;

import com.eypasoft.euframe.user.identity.adapter.in.web.dto.UserProfileResponse;
import com.eypasoft.euframe.user.ledger.adapter.in.web.dto.WalletEntryDTO;
import tools.jackson.databind.json.JsonMapper;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;

class WalletJsonContractTest {
    @Test
    void historyAndProfileKeepLargeAmountsAndIntegerBalancesAsDecimalStrings() throws Exception {
        var mapper = JsonMapper.builder().build();
        var entry = WalletEntryDTO.builder().id(1L).userId(7L).type("BALANCE")
                .amount(new BigDecimal("99999999999999999.99"))
                .balanceBefore(new BigDecimal("0.00")).balanceAfter(new BigDecimal("99999999999999999.99")).build();
        var history = mapper.readTree(mapper.writeValueAsString(entry));
        assertThat(history.path("amount").isTextual()).isTrue();
        assertThat(history.path("amount").asText()).isEqualTo("99999999999999999.99");
        assertThat(history.path("balanceAfter").asText()).isEqualTo("99999999999999999.99");
        assertThat(history.path("balanceBefore").asText()).isEqualTo("0.00");
        var profile = new UserProfileResponse();
        profile.setBalance(entry.getBalanceAfter());
        profile.setPoints(Long.MAX_VALUE);
        var body = mapper.readTree(mapper.writeValueAsString(profile));
        assertThat(body.path("balance").isTextual()).isTrue();
        assertThat(body.path("points").isTextual()).isTrue();
        assertThat(body.path("points").asText()).isEqualTo("9223372036854775807");
    }
}
