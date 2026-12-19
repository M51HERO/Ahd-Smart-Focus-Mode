"""Headless Android-side protocol simulation used by CI."""

from __future__ import annotations

import argparse
import json
import sys
from datetime import datetime, timezone
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

from reference import ReplayLedger, build_message, day_id, manifest_hash, parse_and_verify  # noqa: E402


def run_simulation() -> dict[str, object]:
    secret = bytes.fromhex("000102030405060708090a0b0c0d0e0f101112131415161718191a1b1c1d1e1f")
    pair_id = bytes.fromhex("00112233445566778899aabbccddeeff")
    manifest = {
        "dayId": "2026-12-19",
        "tasks": [{"id": "focus", "state": "locked"}],
        "policy": {"exemptions": []},
    }
    zone_id = "Asia/Damascus"
    digest = manifest_hash(manifest)
    ledger = ReplayLedger()

    poll_nonce = bytes.fromhex("102030405060708090a0b0c0d0e0f000")
    poll_body, poll_mac = build_message(
        secret=secret,
        message_type="poll_request",
        direction="phone_to_pc",
        pair_id=pair_id,
        sequence=1,
        nonce=poll_nonce,
        payload={"dayId": manifest["dayId"], "zoneId": zone_id, "manifestHash": digest, "requestedTaskIds": ["focus"]},
    )
    poll = parse_and_verify(secret=secret, body=poll_body, signature_value=poll_mac)
    ledger.accept(pair_id=pair_id, direction=poll["direction"], nonce=poll_nonce, sequence=poll["sequence"], now=1_000)

    response_nonce = bytes.fromhex("2030405060708090a0b0c0d0e0f00010")
    response_body, response_mac = build_message(
        secret=secret,
        message_type="poll_response",
        direction="pc_to_phone",
        pair_id=pair_id,
        sequence=1,
        nonce=response_nonce,
        payload={
            "pcTimeUtc": "2026-12-19T01:02:03Z",
            "zoneId": zone_id,
            "dayId": day_id(datetime(2026, 12, 19, 1, 2, 3, tzinfo=timezone.utc), zone_id),
            "manifestHash": digest,
            "tasks": [{"id": "focus", "state": "locked"}],
        },
    )
    response = parse_and_verify(secret=secret, body=response_body, signature_value=response_mac)
    ledger.accept(pair_id=pair_id, direction=response["direction"], nonce=response_nonce, sequence=response["sequence"], now=1_001)

    ack_nonce = bytes.fromhex("30405060708090a0b0c0d0e0f0001020")
    ack_body, ack_mac = build_message(
        secret=secret,
        message_type="ack",
        direction="phone_to_pc",
        pair_id=pair_id,
        sequence=2,
        nonce=ack_nonce,
        payload={"manifestHash": digest, "ackSequence": response["sequence"]},
    )
    ack = parse_and_verify(secret=secret, body=ack_body, signature_value=ack_mac)
    ledger.accept(pair_id=pair_id, direction=ack["direction"], nonce=ack_nonce, sequence=ack["sequence"], now=1_002)

    return {
        "simulation": "android-headless",
        "protocolVersion": 1,
        "dayId": response["payload"]["dayId"],
        "manifestHash": digest,
        "pollSequence": poll["sequence"],
        "responseSequence": response["sequence"],
        "ackSequence": ack["sequence"],
        "taskState": response["payload"]["tasks"][0]["state"],
        "result": "passed",
    }


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--output", type=Path)
    args = parser.parse_args()
    result = run_simulation()
    rendered = json.dumps(result, ensure_ascii=False, indent=2) + chr(10)
    if args.output:
        args.output.parent.mkdir(parents=True, exist_ok=True)
        args.output.write_text(rendered, encoding="utf-8")
    print(rendered, end="")


if __name__ == "__main__":
    main()
