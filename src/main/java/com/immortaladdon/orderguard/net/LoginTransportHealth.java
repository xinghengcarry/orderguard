package com.immortaladdon.orderguard.net;

/** One immutable observation; collection is global because Forge's gather event has no connection. */
public record LoginTransportHealth(boolean channelRegistered, boolean payloadListenerRegistered,
                                   boolean gatherHooked, String registrationFailure,
                                   long collectionRevision, Collection collection, String collectionReason) {
    public enum Collection { NEVER, COLLECTED, SKIPPED, FAILED }
    public enum Peer { UNKNOWN, PRESENT, ABSENT, INCOMPATIBLE }
    public enum Payload { UNOBSERVED, COLLECTED, MISSING, INSPECTION_FAILED }
    public enum Phase { NEGOTIATING, REJECTED, RECEIVED, QUEUED, APPLIED, SKIPPED, STALE, CLOSED }
    /** Stored on the Connection/Netty attribute, not an unbounded static connection map. */
    public record ConnectionObservation(long sessionId, long operationId, Phase phase, Peer peer,
                                        Payload payload, String reason) {
        public ConnectionObservation { reason = bounded(reason); }
    }
    public LoginTransportHealth {
        registrationFailure = bounded(registrationFailure);
        collectionReason = bounded(collectionReason);
    }
    public static LoginTransportHealth initial() {
        return new LoginTransportHealth(false, false, false, "", 0, Collection.NEVER, "");
    }
    public LoginTransportHealth collected(Collection result, String reason) {
        return new LoginTransportHealth(channelRegistered, payloadListenerRegistered, gatherHooked,
                registrationFailure, collectionRevision + 1, result, reason);
    }
    private static String bounded(String value) {
        if (value == null) return "";
        return value.length() > 384 ? value.substring(0, 384) : value;
    }
}
