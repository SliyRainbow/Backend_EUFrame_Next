package com.eypasoft.euframe.user.identity.application.command;

/** Input to the identity use case; HTTP validation belongs to the inbound adapter. */
public record PasswordLoginCommand(String account, String password) {
    @Override public String toString() { return "PasswordLoginCommand"; }
}
