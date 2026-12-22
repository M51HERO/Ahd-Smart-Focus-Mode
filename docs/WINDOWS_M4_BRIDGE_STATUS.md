# Windows M4 bridge status

**Status date:** 2026-12-22 (UTC)

This milestone adds a Windows-side protocol core, an automated smoke executable, and an immutable frozen-manifest storage foundation in the WPF app's SQLite store. It is not yet a complete M4 pairing or sync implementation, and it is not a release acceptance record.

The windows/BridgeCore directory contains the PROTOCOL_V1 HMAC/canonical-message verifier, an HTTPS-only Kestrel listener bound to an explicit private IPv4 endpoint, local endpoint checks, and DurableReplayLedger. The ledger records nonce and per-direction sequence state in a JSON file, flushes the temporary file before replacement, and uses a named mutex plus a reload under that lock so multiple live instances do not make decisions from stale state. The Windows workflow runs windows/BridgeCore.Smoke, which checks valid and missing/tampered signatures, nonce and stale-sequence rejection, cross-instance refresh, and persistence after reload.

The required Windows .NET SDK is not installed in the current local environment, so the smoke executable has not been run locally. CI wiring is present, but this document does not assert a passing Windows CI result; the workflow must complete successfully to establish that evidence.

## Frozen manifest storage foundation

The WPF plan-freeze action now saves the selected plan and an immutable FrozenManifest in the same SQLite transaction that marks the day frozen. The manifest uses the PROTOCOL_V1 fields, compact UTF-8 JSON with canonical key order, numeric task IDs encoded as strings, zero-based ordinals, parentId null for the root-only plans currently supported by the UI, and the fixed policy {"protection":"frozen"}. The SHA-256 digest is stored as unpadded base64url and checked whenever the manifest is read. SQLite triggers reject updates, deletes, and replace-style inserts for an existing manifest. A missing plan, a required-task count outside 1–5, or a non-IANA zone identifier fails without leaving the day frozen. The current UI maps the Windows system time zone to an IANA ID; a user-selectable zone setting is not implemented.

The Windows runtime smoke path checks exact canonical bytes and hash, reload after store reconstruction, preservation after task edits and repeat freeze, database-level immutability including INSERT OR REPLACE, atomic rollback of an invalid replacement plan, and fail-closed behavior for missing plans and invalid zones. This only establishes immutable manifest persistence. Transport integration must still enforce the protocol's 48 KiB payload limit when returning a manifest. The WPF app still does not reference Covenant.Bridge.Core.csproj, and manifest storage is not transactionally coupled to DurableReplayLedger or protocol request handling.

The app still does not reference Covenant.Bridge.Core.csproj. There is no implemented one-use QR pairing flow, pairing-secret/certificate-fingerprint persistence, Android HTTPS client with certificate pinning, or application-backed IBridgeRequestProcessor. The ledger API is not transactionally coupled to the frozen manifest, task status, or acknowledgement event store. Those gaps prevent this work from meeting the full protocol's atomic apply requirements and prevent an end-to-end pairing/sync claim. Keep Windows M4 and final release gated until that integration is implemented and exercised in CI and on real devices.

To run the automated core checks on a machine with the .NET 10 SDK:

    dotnet run --project windows/BridgeCore.Smoke/BridgeCore.Smoke.csproj --configuration Release
