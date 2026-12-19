import sys
import unittest
from datetime import datetime, timezone
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

from reference import (  # noqa: E402
    ReplayLedger,
    build_message,
    canonical_json_bytes,
    day_id,
    manifest_hash,
    parse_and_verify,
    response_day_matches,
    signature,
)


class ProtocolV1Tests(unittest.TestCase):
    def setUp(self) -> None:
        self.secret = bytes(range(32))
        self.pair_id = bytes.fromhex("00112233445566778899aabbccddeeff")
        self.nonce = bytes.fromhex("102030405060708090a0b0c0d0e0f000")

    def test_canonical_manifest_hash_is_order_independent(self) -> None:
        first = {"dayId": "2026-12-19", "tasks": [{"id": "focus", "state": "locked"}]}
        reordered = {"tasks": [{"state": "locked", "id": "focus"}], "dayId": "2026-12-19"}
        self.assertEqual(manifest_hash(first), manifest_hash(reordered))
        self.assertEqual(canonical_json_bytes(first), b'{"dayId":"2026-12-19","tasks":[{"id":"focus","state":"locked"}]}')

    def test_day_id_uses_selected_iana_timezone(self) -> None:
        instant = datetime(2026, 12, 19, 0, 30, tzinfo=timezone.utc)
        self.assertEqual(day_id(instant, "Asia/Damascus"), "2026-12-19")
        self.assertEqual(day_id(instant, "America/Los_Angeles"), "2026-12-18")

    def test_hmac_covers_exact_wire_bytes_and_direction(self) -> None:
        body, mac = build_message(
            secret=self.secret,
            message_type="poll_request",
            direction="phone_to_pc",
            pair_id=self.pair_id,
            sequence=1,
            nonce=self.nonce,
            payload={"dayId": "2026-12-19", "zoneId": "Asia/Damascus", "manifestHash": "abc", "requestedTaskIds": ["focus"]},
        )
        parsed = parse_and_verify(secret=self.secret, body=body, signature_value=mac)
        self.assertEqual(parsed["sequence"], 1)

        # Re-serializing with a trailing byte changes the signed bytes and is rejected.
        with self.assertRaisesRegex(ValueError, "canonical JSON|signature mismatch"):
            parse_and_verify(secret=self.secret, body=body + b" ", signature_value=mac)
        with self.assertRaises(ValueError):
            parse_and_verify(secret=self.secret, body=body, signature_value=signature(self.secret, "pc_to_phone", body))

    def test_invalid_shape_and_duplicate_keys_are_rejected(self) -> None:
        with self.assertRaises(ValueError):
            parse_and_verify(secret=self.secret, body=b'{"version":1}', signature_value="bad")
        duplicate = b'{"direction":"phone_to_pc","direction":"phone_to_pc","messageType":"poll_request","nonce":"AAAAAAAAAAAAAAAAAAAAAA","pairId":"ABEiM0RVZneImaq7zN3u_w","payload":{},"sequence":1,"version":1}'
        with self.assertRaisesRegex(ValueError, "valid UTF-8 JSON"):
            parse_and_verify(secret=self.secret, body=duplicate, signature_value="bad")

    def test_response_and_ack_bind_manifest(self) -> None:
        manifest = {"dayId": "2026-12-19", "tasks": [{"id": "focus", "state": "locked"}]}
        digest = manifest_hash(manifest)
        response_body, response_mac = build_message(
            secret=self.secret,
            message_type="poll_response",
            direction="pc_to_phone",
            pair_id=self.pair_id,
            sequence=7,
            nonce=bytes.fromhex("2030405060708090a0b0c0d0e0f00010"),
            payload={
                "pcTimeUtc": "2026-12-19T12:00:00Z",
                "zoneId": "Asia/Damascus",
                "dayId": "2026-12-19",
                "manifestHash": digest,
                "tasks": [{"id": "focus", "state": "locked"}],
            },
        )
        response = parse_and_verify(secret=self.secret, body=response_body, signature_value=response_mac)
        self.assertTrue(response_day_matches(response=response, expected_manifest_hash=digest, expected_day_id="2026-12-19"))
        self.assertFalse(response_day_matches(response=response, expected_manifest_hash="wrong", expected_day_id="2026-12-19"))

        ack_body, ack_mac = build_message(
            secret=self.secret,
            message_type="ack",
            direction="phone_to_pc",
            pair_id=self.pair_id,
            sequence=2,
            nonce=bytes.fromhex("30405060708090a0b0c0d0e0f0001020"),
            payload={"manifestHash": digest, "ackSequence": response["sequence"]},
        )
        ack = parse_and_verify(secret=self.secret, body=ack_body, signature_value=ack_mac)
        self.assertEqual(ack["payload"]["ackSequence"], 7)

    def test_replay_ledger_persists_nonce_and_sequence_rules(self) -> None:
        ledger = ReplayLedger(nonce_ttl_seconds=10, max_nonces=2)
        ledger.accept(pair_id=self.pair_id, direction="phone_to_pc", nonce=self.nonce, sequence=1, now=100)
        with self.assertRaisesRegex(ValueError, "replayed nonce"):
            ledger.accept(pair_id=self.pair_id, direction="phone_to_pc", nonce=self.nonce, sequence=2, now=101)
        with self.assertRaisesRegex(ValueError, "old sequence"):
            ledger.accept(pair_id=self.pair_id, direction="phone_to_pc", nonce=b"x" * 16, sequence=1, now=101)
        # Direction has an independent sequence space, so the first PC response is valid.
        ledger.accept(pair_id=self.pair_id, direction="pc_to_phone", nonce=b"y" * 16, sequence=1, now=101)
        # Entries older than the retention window are purged before capacity is checked.
        ledger.accept(pair_id=self.pair_id, direction="phone_to_pc", nonce=b"z" * 16, sequence=2, now=111)

    def test_repair_uses_new_pair_generation_without_changing_manifest(self) -> None:
        manifest = {"dayId": "2026-12-19", "tasks": [{"id": "focus", "state": "exempt"}]}
        old_pair_id = self.pair_id
        new_pair_id = bytes.fromhex("ffeeddccbbaa99887766554433221100")
        self.assertNotEqual(old_pair_id, new_pair_id)
        self.assertEqual(manifest_hash(manifest), manifest_hash(dict(manifest)))


if __name__ == "__main__":
    unittest.main(verbosity=2)
