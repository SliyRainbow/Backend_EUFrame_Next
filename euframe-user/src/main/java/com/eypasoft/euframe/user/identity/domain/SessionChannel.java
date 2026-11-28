package com.eypasoft.euframe.user.identity.domain;

/** A refresh credential is redeemable only by the client that opened its session family. */
public enum SessionChannel {
    WEB, NATIVE
}
