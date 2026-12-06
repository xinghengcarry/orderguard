# 0.4.6 profession content switches

Closing a profession in 0.4.5 failed before the DCR write because its Mixin plugin requested untransformed bytecode, which the real ModLauncher provider rejects. The resulting capability errors blocked otherwise supported content changes. Use the provider's default supported ClassNode inspection path; retain capability checks and real content filters.

Validation: Java 17 build; 9 actual Mixin targets / 304 checks; real installed Mixin/ModLauncher provider on the reproduction pack's resources (legacy failure reproduced, Java17 and Java25 candidate pass, 50 accepted targets and 13 absent optional targets, no unsupported adapters). The provider harness supplies a resource-only transformer loader and does not claim full Forge startup.

An existing Forge47.4.23 dedicated runtime was separately started twice. LEIYU and STELLAR_AXIS closing/reopening all supported categories passed through the production capability check and DCR authority path, including idempotence, gameplay cache reads, normal persistence across JVM restart, and restoration. 283 command checks plus 16 startup checks passed. The old probe bypassed capability checks; it now calls the same four-argument service as ContentNet. Existing test runtime files and original content masks were restored. No client or new world was created.

Candidate: 624,033 bytes, SHA-256 `61aec3444a5bafe26af60faa1e4195914bf5247fc2119cfc0fa2c49ac339959e`. Channels remain og2/oghud2. Full reproduction-pack client UI interaction, combat filtering and remote multiplayer still require retesting. The dedicated test used the local hotfix1 core and career pack, not every external DLC.
