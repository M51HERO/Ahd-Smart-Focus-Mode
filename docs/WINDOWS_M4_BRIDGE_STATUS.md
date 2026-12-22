# Windows M4 bridge status

**Status date:** 2026-12-22 (UTC)

This milestone adds a Windows-side protocol core and an automated smoke executable. It is not yet a complete M4 pairing or sync implementation, and it is not a release acceptance record.

The windows/BridgeCore directory contains the PROTOCOL_V1 HMAC/canonical-message verifier, an HTTPS-only Kestrel listener bound to an explicit private IPv4 endpoint, local endpoint checks, and DurableReplayLedger. The ledger records nonce and per-direction sequence state in a JSON file, flushes the temporary file before replacement, and uses a named mutex plus a reload under that lock so multiple live instances do not make decisions from stale state. The Windows workflow runs windows/BridgeCore.Smoke, which checks valid and missing/tampered signatures, nonce and stale-sequence rejection, cross-instance refresh, and persistence after reload.

The required Windows .NET SDK is not installed in the current local environment, so the smoke executable has not been run locally. CI wiring is present, but this document does not assert a passing Windows CI result; the workflow must complete successfully to establish that evidence.

The app still does not reference Covenant.Bridge.Core.csproj. There is no implemented one-use QR pairing flow, pairing-secret/certificate-fingerprint persistence, Android HTTPS client with certificate pinning, or application-backed IBridgeRequestProcessor. The ledger API is not transactionally coupled to the frozen manifest, task status, or acknowledgement event store. Those gaps prevent this work from meeting the full protocol's atomic apply requirements and prevent an end-to-end pairing/sync claim. Keep Windows M4 and final release gated until that integration is implemented and exercised in CI and on real devices.

To run the automated core checks on a machine with the .NET 10 SDK:

    dotnet run --project windows/BridgeCore.Smoke/BridgeCore.Smoke.csproj --configuration Release
