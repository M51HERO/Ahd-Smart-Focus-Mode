# Windows M4 bridge status

**Status date:** 2026-12-22 (UTC)

This milestone adds a Windows-side protocol core and an automated smoke executable. It is not a complete M4 pairing or sync implementation, and it is not a release acceptance record.

The windows/BridgeCore directory contains the PROTOCOL_V1 HMAC/canonical-message verifier, an HTTPS-only Kestrel listener bound to an explicit private IPv4 endpoint, local endpoint checks, and DurableReplayLedger. The ledger records nonce and per-direction sequence state in a JSON file, flushes the temporary file before replacement, and uses a named mutex plus a reload under that lock so multiple live instances do not make decisions from stale state. The Windows workflow runs windows/BridgeCore.Smoke, which checks valid and missing/tampered signatures, nonce and stale-sequence rejection, cross-instance refresh, and persistence after reload.

CI #47 (2026-12-22, commit b2e14eb35c02e5ecf7b76ffa00590fefb5d58152) passed the Windows app publish/runtime job and BridgeCore smoke checks. The Windows package artifact is available from [the run's Artifacts section](https://github.com/M51HERO/Ahd-Smart-Focus-Mode/actions/runs/50977766688/artifacts/17514255019); the Windows runtime report is artifact 17513188496. The required Windows .NET SDK is not installed locally, so these checks ran on the GitHub-hosted Windows runner. This evidence does not establish M4 end-to-end integration.

Commit 977471d5812b5d1032c6f9fa694d0c2eb07f7542 adds FrozenManifest-related Windows changes and is under CI #49 validation. It has not passed CI yet, so the changes are not treated here as validated functionality. CI #48 failed on Android API 36; its Windows checks passed, but those artifacts are not a release candidate. CI #47 remains the last fully green run.

The app still does not reference Covenant.Bridge.Core.csproj. There is no implemented one-use QR pairing flow, pairing-secret/certificate-fingerprint persistence, Android HTTPS client with certificate pinning, or application-backed IBridgeRequestProcessor. The replay ledger is not transactionally coupled to manifest data, task status, or acknowledgement event storage. These gaps prevent meeting the protocol's atomic apply requirements and prevent an end-to-end pairing/sync claim. Keep Windows M4 and final release gated until that integration is implemented and exercised in CI and on real devices.

To run the automated core checks on a machine with the .NET 10 SDK:

    dotnet run --project windows/BridgeCore.Smoke/BridgeCore.Smoke.csproj --configuration Release
