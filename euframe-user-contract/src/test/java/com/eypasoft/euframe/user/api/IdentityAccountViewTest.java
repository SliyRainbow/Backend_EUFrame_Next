package com.eypasoft.euframe.user.api;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class IdentityAccountViewTest {

    private static IdentityAccountView account(Long id, String username, String nickname) {
        return new IdentityAccountView(id, username, nickname, null, null, "USER", 1, 0L, 1);
    }

    @Test
    void displayNameOfReturnsFallbackWhenAccountIsNull() {
        assertEquals("用户42", IdentityAccountView.displayNameOf(null, 42L));
    }

    @Test
    void displayNameOfPrefersTrimmedNicknameOverUsername() {
        IdentityAccountView view = account(10L, "alice", "  小爱  ");
        assertEquals("小爱", IdentityAccountView.displayNameOf(view, 99L));
        assertEquals("小爱", view.displayName());
    }

    @Test
    void displayNameOfFallsBackToTrimmedUsernameWhenNicknameBlank() {
        IdentityAccountView view = account(10L, "  alice  ", "   ");
        assertEquals("alice", IdentityAccountView.displayNameOf(view, 99L));
        assertEquals("alice", view.displayName());
    }

    @Test
    void displayNameOfUsesAccountIdWhenNicknameAndUsernameBlank() {
        IdentityAccountView view = account(10L, " ", null);
        assertEquals("用户10", IdentityAccountView.displayNameOf(view, 10L));
        assertEquals("用户10", view.displayName());
    }

    @Test
    void displayNameOfUsesFallbackIdWhenAccountIdIsNullAndNamesBlank() {
        IdentityAccountView view = account(null, null, " ");
        assertEquals("用户42", IdentityAccountView.displayNameOf(view, 42L));
    }
}
