package com.eypasoft.euframe;

import com.eypasoft.euframe.content.adapter.in.web.MediaDownloadTickets;
import com.eypasoft.euframe.content.application.port.out.MediaDeliveryPort.BrowserSession;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import static org.assertj.core.api.Assertions.assertThat;

class MediaDownloadAclIntegrationTest extends ApplicationHttpTestSupport {
    @Test
    void applicationAclCanIssueAndConsumeSessionBoundDownloadTickets(@Autowired MediaDownloadTickets tickets) {
        var browser = new BrowserSession("A".repeat(43));
        var grant = tickets.issue(42, browser);
        assertThat(tickets.consume(42, new BrowserSession("B".repeat(43)), grant.ticket())).isFalse();
        assertThat(tickets.consume(42, browser, grant.ticket())).isTrue();
        assertThat(tickets.consume(42, browser, grant.ticket())).isFalse();
    }
}
