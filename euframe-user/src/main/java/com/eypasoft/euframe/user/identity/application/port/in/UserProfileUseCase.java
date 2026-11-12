package com.eypasoft.euframe.user.identity.application.port.in;

import com.eypasoft.euframe.user.identity.application.query.UserProfileView;
import com.eypasoft.euframe.user.identity.application.command.UpdateProfileCommand;
import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.user.ledger.domain.WalletHistoryEntry;

public interface UserProfileUseCase {
    UserProfileView getMyProfile(Long userId);
    UserProfileView getUserProfile(Long targetUserId, Long viewerId);
    PageResult<UserProfileView> getFollowers(Long userId, Long viewerId, int page, int size);
    PageResult<UserProfileView> getFollowing(Long userId, Long viewerId, int page, int size);
    UserProfileView updateProfile(Long userId, UpdateProfileCommand command);
    PageResult<WalletHistoryEntry> getWalletHistory(Long userId, String type, int page, int size);
}
