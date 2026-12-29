# Windows M4 bridge status

**Status date:** 2026-12-26 (UTC)

The WPF app now includes a Windows-side pairing and sync implementation. The Windows build and smoke checks passed in [CI #92](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/52456020232/artifacts/18116304727). Field validation of pairing remains open. See [validation and release status](VALIDATION_AND_RELEASE_STATUS.md) for CI and package evidence.

The windows/BridgeCore directory contains the PROTOCOL_V1 HMAC/canonical-message verifier, an HTTPS-only Kestrel listener bound to an explicit private IPv4 endpoint, local endpoint checks, and DurableReplayLedger. The ledger records nonce and per-direction sequence state in a JSON file, flushes the temporary file before replacement, and uses a named mutex plus a reload under that lock so multiple live instances do not make decisions from stale state. The Windows workflow runs windows/BridgeCore.Smoke, which checks valid and missing/tampered signatures, nonce and stale-sequence rejection, cross-instance refresh, and persistence after reload.

CI #52 (2026-12-22, commit 5b7e5e6d2aa0d930309f5e7c093c97f45d78883b) passed all five jobs, including Windows publish/runtime, BridgeCore smoke checks, and Android API 29/API 36 runtime tests (15/15 each). The Windows package artifact is [Covenant-windows](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/50988202528/artifacts/17516084670); its archive digest is sha256:66df7d892a01455b36214e7ad21633fea23d2f1c548a31f84552e17f16f6ee2b. The Windows runtime report is artifact 17517790734 with digest sha256:45d9414f17c112c9be5c97b31a95d8c1ab0cda9d06aae83640be292db6aec408. These checks ran on a GitHub-hosted Windows runner. This evidence does not establish M4 end-to-end integration.

The immutable frozen-plan store was added in commit 977471d5812b5d1032c6f9fa694d0c2eb07f7542 and passed CI #49; it is included in CI #52. TaskStore writes canonical compact UTF-8 JSON and a SHA-256 base64url digest in the same transaction as freezing the plan. SQLite triggers reject update, delete, and replace operations on the saved manifest. Smoke checks cover persistence after reopening, canonical bytes/hash, repeated freeze/edit behavior, rejected replacement, rollback on invalid replacement, missing-plan fail-closed behavior, and requiring an IANA zone.

Commit 2f4d2cab adds detection for legacy frozen plans that lack a manifest. It keeps the legacy plan frozen, blocks edits/deletion of referenced tasks, and shows a clear compatibility message rather than generating a snapshot silently. CI #51 identified and failed on a C# smoke compile issue; commit 5b7e5e6 fixed it, and CI #52 passed the Windows compatibility smoke and all other jobs. The Android runtime reports are artifacts 17518184428 (API 29, sha256:e3881a8f084b79ea60d183ad961c0f5eaf90bcea9eaa6b524d7b31706455b884) and 17519120240 (API 36, sha256:32f7fdd9830d58a36996a388eae55de77e8ebb394d30416ef7b5d2558af24e21).

## Current Windows implementation

- **Pair phone** displays a one-use QR code for an explicitly selected private IPv4 address. A matching confirmation over pinned HTTPS activates the pairing. The invitation expires after five minutes or when the pairing window is closed. The Windows user profile stores the active pairing and TLS private key in one DPAPI-protected record.
- WPF uses the BridgeCore HTTPS listener and the SQLite task store. Accepted polls and acknowledgements commit replay state with the corresponding response or receipt records. The status line and tray show delivery only for a frozen plan with a receipt for the active pairing.
- The updated WPF smoke covers invitation shape, one-use confirmation, cancellation and expiry, persistence and rotation, signed PC date reporting, and delivery after an acknowledgement. These checks passed on the Windows runner in #92. The smoke calls the enrollment and request processors directly, so a real phone and PC on the same private LAN must still verify QR scanning, pinned HTTPS, firewall configuration, restart, re-pairing and delivery.
- A local run passed all 12 Python protocol tests. Syntax parsing found no errors in the changed Windows C#, XAML and project files. The local host has the .NET runtime without an SDK, so these results do not establish a build or WPF launch for the updated source.

Final release remains gated on the required real-device field acceptance.

To run the automated core checks on a machine with the .NET 10 SDK:

    dotnet run --project windows/BridgeCore.Smoke/BridgeCore.Smoke.csproj --configuration Release
