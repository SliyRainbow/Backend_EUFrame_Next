package com.eypasoft.euframe.content.application.command;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.content.domain.model.MediaAsset;
import com.eypasoft.euframe.content.domain.model.MediaAssetStatus;
import com.eypasoft.euframe.content.domain.model.MediaKind;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class RetainedDownloadAssetsTest {
    @Test
    void retainingAnExistingSharedFileDoesNotAuthorizeAttachingOtherUsersFiles() {
        var file = mock(MediaAsset.class);
        when(file.ownerId()).thenReturn(9L);
        when(file.status()).thenReturn(MediaAssetStatus.READY);
        when(file.kind()).thenReturn(MediaKind.AUDIO);
        var fresh = new ReferencedAssets(Map.of(42L, file), 7L);
        assertThatThrownBy(() -> fresh.require(42L, MediaKind.AUDIO, "Audio")).isInstanceOf(BusinessException.class);
        var retained = new ReferencedAssets(Map.of(42L, file), 7L, Set.of(42L));
        assertThat(retained.require(42L, MediaKind.AUDIO, "Audio")).isSameAs(file);
        assertThatThrownBy(() -> retained.require(42L, MediaKind.IMAGE, "Image")).isInstanceOf(BusinessException.class);
        when(file.status()).thenReturn(MediaAssetStatus.QUARANTINED);
        assertThatThrownBy(() -> retained.require(42L, MediaKind.AUDIO, "Audio")).isInstanceOf(BusinessException.class);
    }
}
