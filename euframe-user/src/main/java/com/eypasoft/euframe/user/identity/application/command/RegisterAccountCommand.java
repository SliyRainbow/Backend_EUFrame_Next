package com.eypasoft.euframe.user.identity.application.command;

/** Input to the identity use case; HTTP validation belongs to the inbound adapter. */
public record RegisterAccountCommand(String username, String nickname, String email, String password, String code) {
    @Override public String toString() { return "RegisterAccountCommand"; }
}
