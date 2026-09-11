package com.eypasoft.euframe.content.adapter.out.delivery;

import com.eypasoft.euframe.content.application.port.out.MediaDeliveryPort;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;

/** Emits one deterministic Java gateway URL for the prototype Worker's token verifier. */
public final class WorkerGatewayCompatibilityFixture {

    private WorkerGatewayCompatibilityFixture() {
    }

    public static void main(String[] args) {
        byte[] secret = new byte[32];
        for (int index = 0; index < secret.length; index++) secret[index] = (byte) (index + 1);
        WorkerGatewaySigner signer = new WorkerGatewaySigner(
                "https://bucket.eqmemory.cn",
                "bucket.eqmemory.cn",
                "v1",
                Base64.getEncoder().encodeToString(secret),
                true,
                new ObjectMapper(),
                Clock.fixed(Instant.parse("2026-08-06T00:00:00Z"), ZoneOffset.UTC)
        );
        System.out.print(signer.issue(
                "content/42/2026/08/brand-video.mp4",
                "brand-video.mp4",
                MediaDeliveryPort.Disposition.INLINE
        ).url());
    }
}
