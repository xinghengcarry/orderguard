# 0.4.5 compatibility and recovery

This release preserves canonical ordering and expanded HUD behavior while making recoverable configuration, observation and entity failures local. Explicitly disabled DLC content stays disabled.

## Behavior

- Parse configuration per field, preserve explicit false/off values, and retain valid in-memory settings when backup or persistence fails.
- Read native core registration order per table. Support equivalent construction and helper names without a runtime core JAR hash allowlist. Reject unknown mutations whose final order cannot be established.
- Keep Profession/Talent in one transaction; allow independent TAGS work. Attest final identities and contents before publishing. Recover transient watchdog reads without runtime reordering.
- Repair extension Debuff ordinals by identity and migrate identifiable switch, EnumMap and EnumSet caches transactionally. Use mounted NIO resources for nested Forge archives.
- Retry HUD dictionary/entity updates locally. Bound held samples to five seconds, then show known local effects with a recovery message; reject stale-session conflicts before they can affect a new session.
- Use public Forge multi-round login and bind each actual outbound query to its connection, channel, nonce and transaction index. Remove private handshake-field dependencies and the separate 15-second preparation timer.
- Select optional Mixin adapters by their actual capabilities. Use verified dispatcher boundaries to skip disabled callbacks without per-tick error logging, while retaining cleanup and neutral event behavior.
- Preserve DCR's last confirmed state within one world, retry reads, verify writes and compensate failed changes. Unknown initial authority is not treated as all content enabled.

The layout channel is **og2**, and the HUD channel is **oghud2**. Both peers must update. The existing `og1-` layout digest prefix describes the digest format, not the channel protocol. Configuration schema remains 2.

## Verification scope

Built with Java 17 / Forge 47.4.28. The fixed artifact is 624,038 bytes, SHA-256 `f18488ef504ac655cd491953fcecd00fc34701d7eb46feee19718ace35b8a76d`.

- Configuration recovery: 133 assertions.
- Native registration parsing: both supplied public 1.3 cores, each with 158 compatibility assertions, 16 executed mutation scenarios and the original swap counterexample.
- Debuff repair/cache checks on Java 17 and 21, including actual Inventor injection, Cataclysm Mixin and nested Forge resources.
- Production HUD recovery: 40 checks; real Forge PLAY dispatch: 33 checks; wire contract: 207 checks.
- Real Forge 47.4.23 and 47.4.28 login dispatch: 104 checks per version. Built-artifact transport: 113 checks including class-source verification. The final artifact's 70 transport/dependency classes are byte-for-byte identical after the same reverse mapping.
- Content bridge: 203 architecture, 62 boundary and 42 controlled transport checks.
- Actual transformed callback dispatch: 119 checks, with 1,200 disabled tick/Mana calls for each executed shape. Minecraft, DCR and logging ports are isolated. See `tests045/mixin/README-dispatcher.md`.
- Fixed-artifact regression: 12 selected groups pass; nine complete, three explicitly partial. Optional Plague/Fanren registration, Redeemer pools and Taiji owner-election fixtures are absent in those groups.
- Artifact verification: 93 checks, including 254 Java 17 classes, both protocols and active HUD Mixin configuration.

These are offline checks, not a complete Forge startup, a gameplay run, remote multiplayer acceptance or a real-world disk persistence test. No test worlds or snapshots were created.

## Retained boundaries

Identity ambiguity, missing required host entries, native save semantics, content conservation, rollback, administrator permissions and session ownership remain checked.

RegularEnumSet to JumboEnumSet migration can rebind audited static aliases; it does not traverse arbitrary heap references or custom ordinal caches. A populated cache whose identities were already lost through duplicate ordinals cannot be reconstructed by guessing.

Unknown/public callback holders retain an explicit unsupported capability when the complete dispatch boundary cannot be proved. Verified private holders use the supported proxy or concrete callback path. Ordinary errors retain the framework's original logging behavior.

The repository README and description only change the version; technical details are kept in this separate document.
