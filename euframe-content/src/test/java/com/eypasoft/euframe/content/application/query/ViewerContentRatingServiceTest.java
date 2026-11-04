package com.eypasoft.euframe.content.application.query;

import com.eypasoft.euframe.common.security.AuthenticatedAccount;
import com.eypasoft.euframe.common.service.RuntimeSettingsProvider;
import com.eypasoft.euframe.content.application.port.out.ViewerAccessPassPort;
import com.eypasoft.euframe.content.domain.model.ContentRating;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 分级门禁唯一判定入口的策略矩阵。这里的每一行都是安全语义，
 * 改动任何一行都等于改动「谁能看到什么」。
 */
class ViewerContentRatingServiceTest {

    @Test
    void guestFollowsConfiguredGuestCeiling() {
        assertEquals(ContentRating.GENERAL, service("GENERAL", "TEEN").viewerRating(null));
        assertEquals(ContentRating.TEEN, service("TEEN", "TEEN").viewerRating(null));
    }

    @Test
    void guestNeverTriggersAPassLookup() {
        ViewerAccessPassPort passes = mock(ViewerAccessPassPort.class);
        new ViewerContentRatingService(settings("GENERAL", "TEEN"), passes).viewerRating(null);
        verifyNoInteractions(passes);
    }

    @Test
    void memberWithoutPassFollowsConfiguredDefault() {
        assertEquals(ContentRating.TEEN,
                service("GENERAL", "TEEN").viewerRating(member(7L, "USER")));
    }

    @Test
    void activePassLiftsTheCeiling() {
        ViewerContentRatingService service = service("GENERAL", "TEEN", 7L, ContentRating.ADULT);
        assertEquals(ContentRating.ADULT, service.viewerRating(member(7L, "USER")));
    }

    /** 通行证只会抬高、不会压低：配置默认 MATURE 时，一张 TEEN 通行证不能把人压回 TEEN。 */
    @Test
    void passNeverLowersTheConfiguredDefault() {
        ViewerContentRatingService service = service("GENERAL", "MATURE", 7L, ContentRating.TEEN);
        assertEquals(ContentRating.MATURE, service.viewerRating(member(7L, "USER")));
    }

    @Test
    void moderatorsAlwaysSeeEverything() {
        assertEquals(ContentRating.ADULT, service("GENERAL", "TEEN").viewerRating(member(1L, "ADMIN")));
        assertEquals(ContentRating.ADULT, service("GENERAL", "TEEN").viewerRating(member(2L, "EDITOR")));
    }

    /** TEEN 要有通行证：登录但没有通行证的人，在缺省配置下只能看 GENERAL。 */
    @Test
    void memberWithoutPassSeesOnlyGeneralUnderTheDefaultPolicy() {
        assertEquals(ContentRating.GENERAL, service("GENERAL", "GENERAL").viewerRating(member(7L, "USER")));
        assertEquals(ContentRating.TEEN, service("GENERAL", "GENERAL", 7L, ContentRating.TEEN).viewerRating(member(7L, "USER")));
        assertEquals(ContentRating.GENERAL, ViewerContentRatingService.MEMBER_FALLBACK);
    }

    /** 配置值烂掉时必须收紧到缺省档，而不是放大权限。 */
    @Test
    void unparseableConfigurationFailsClosed() {
        assertEquals(ViewerContentRatingService.GUEST_FALLBACK,
                service("EVERYTHING", "TEEN").viewerRating(null));
        assertEquals(ViewerContentRatingService.MEMBER_FALLBACK,
                service("GENERAL", "??").viewerRating(member(7L, "USER")));
    }

    private static ViewerContentRatingService service(String guest, String member) {
        return service(guest, member, -1L, null);
    }

    private static ViewerContentRatingService service(String guest, String member, long passUser, ContentRating pass) {
        ViewerAccessPassPort passes = mock(ViewerAccessPassPort.class);
        when(passes.activePassRating(passUser)).thenReturn(Optional.ofNullable(pass));
        return new ViewerContentRatingService(settings(guest, member), passes);
    }

    private static RuntimeSettingsProvider settings(String guest, String member) {
        RuntimeSettingsProvider settings = mock(RuntimeSettingsProvider.class);
        when(settings.guestViewerRating()).thenReturn(guest);
        when(settings.defaultViewerRating()).thenReturn(member);
        return settings;
    }

    private static AuthenticatedAccount member(long id, String role) {
        AuthenticatedAccount account = mock(AuthenticatedAccount.class);
        when(account.getId()).thenReturn(id);
        when(account.getRole()).thenReturn(role);
        return account;
    }
}
