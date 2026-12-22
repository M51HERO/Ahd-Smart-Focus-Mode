import sys
import unittest
from datetime import datetime, timezone
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

from reference import (  # noqa: E402
    MAX_PAYLOAD_BYTES,
    ReplayLedger,
    build_message,
    canonical_json_bytes,
    day_id,
    manifest_hash,
    parse_and_verify,
    response_day_matches,
    signature,
    validate_frozen_manifest,
)


class ProtocolV1Tests(unittest.TestCase):
    def setUp(self) -> None:
        self.secret = bytes(range(32))
        self.pair_id = bytes.fromhex("00112233445566778899aabbccddeeff")
        self.nonce = bytes.fromhex("102030405060708090a0b0c0d0e0f000")
        self.manifest = {
            "dayId": "2026-12-19",
            "zoneId": "Asia/Damascus",
            "tasks": [
                {"id": "focus", "parentId": None, "required": True, "ordinal": 0},
                {"id": "reading", "parentId": None, "required": False, "ordinal": 1},
            ],
            "policy": {"protection": "frozen"},
        }

    def test_canonical_manifest_hash_is_order_independent(self) -> None:
        reordered = {
            "policy": {"protection": "frozen"},
            "tasks": [
                {"ordinal": 0, "required": True, "parentId": None, "id": "focus"},
                {"ordinal": 1, "required": False, "parentId": None, "id": "reading"},
            ],
            "zoneId": "Asia/Damascus",
            "dayId": "2026-12-19",
        }
        self.assertEqual(manifest_hash(self.manifest), manifest_hash(reordered))
        self.assertEqual(
            canonical_json_bytes(self.manifest),
            b'{"dayId":"2026-12-19","policy":{"protection":"frozen"},"tasks":[{"id":"focus","ordinal":0,"parentId":null,"required":true},{"id":"reading","ordinal":1,"parentId":null,"required":false}],"zoneId":"Asia/Damascus"}',
        )

    def test_mutable_task_status_is_outside_manifest_hash(self) -> None:
        digest = manifest_hash(self.manifest)
        response_status = [{"id": "focus", "state": "completed"}]
        self.assertEqual(digest, manifest_hash(self.manifest))
        self.assertNotIn("state", self.manifest["tasks"][0])
        with self.assertRaisesRegex(ValueError, "mutable"):
            manifest_hash({**self.manifest, "tasks": [{**self.manifest["tasks"][0], "state": response_status[0]["state"]}]})

    def test_invalid_empty_or_zero_required_manifest_is_rejected(self) -> None:
        for tasks in ([], [{"id": "optional", "parentId": None, "required": False, "ordinal": 0}]):
            invalid = {**self.manifest, "tasks": tasks}
            with self.assertRaises(ValueError):
                validate_frozen_manifest(invalid)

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
            payload={"dayId": "2026-12-19", "zoneId": "Asia/Damascus", "manifestHash": None, "requestedTaskIds": []},
        )
        parsed = parse_and_verify(secret=self.secret, body=body, signature_value=mac)
        self.assertEqual(parsed["sequence"], 1)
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

    def test_payload_limit_counts_canonical_utf8_bytes_separately_from_body_limit(self) -> None:
        empty_payload_size = len(canonical_json_bytes({"blob": ""}))
        at_limit_payload = {"blob": "a" * (MAX_PAYLOAD_BYTES - empty_payload_size)}
        at_limit_body, at_limit_mac = build_message(
            secret=self.secret, message_type="poll_request", direction="phone_to_pc", pair_id=self.pair_id,
            sequence=1, nonce=self.nonce, payload=at_limit_payload,
        )
        self.assertEqual(len(canonical_json_bytes(at_limit_payload)), MAX_PAYLOAD_BYTES)
        self.assertLess(len(at_limit_body), 64 * 1024)
        self.assertEqual(parse_and_verify(secret=self.secret, body=at_limit_body, signature_value=at_limit_mac)["payload"], at_limit_payload)

        above_limit_payload = {"blob": "a" * (MAX_PAYLOAD_BYTES - empty_payload_size + 1)}
        above_limit_body, above_limit_mac = build_message(
            secret=self.secret, message_type="poll_request", direction="phone_to_pc", pair_id=self.pair_id,
            sequence=1, nonce=self.nonce, payload=above_limit_payload,
        )
        self.assertLess(len(above_limit_body), 64 * 1024)
        with self.assertRaisesRegex(ValueError, "48 KiB"):
            parse_and_verify(secret=self.secret, body=above_limit_body, signature_value=above_limit_mac)

        unicode_payload = {"blob": "é" * ((MAX_PAYLOAD_BYTES - empty_payload_size) // 2 + 1)}
        unicode_body, unicode_mac = build_message(
            secret=self.secret, message_type="poll_request", direction="phone_to_pc", pair_id=self.pair_id,
            sequence=1, nonce=self.nonce, payload=unicode_payload,
        )
        self.assertLess(len(unicode_body), 64 * 1024)
        with self.assertRaisesRegex(ValueError, "48 KiB"):
            parse_and_verify(secret=self.secret, body=unicode_body, signature_value=unicode_mac)

    def test_bootstrap_delivers_manifest_before_phone_knows_hash(self) -> None:
        request_body, request_mac = build_message(
            secret=self.secret, message_type="poll_request", direction="phone_to_pc", pair_id=self.pair_id,
            sequence=1, nonce=self.nonce,
            payload={"dayId": "2026-12-19", "zoneId": "Asia/Damascus", "manifestHash": None, "requestedTaskIds": []},
        )
        request = parse_and_verify(secret=self.secret, body=request_body, signature_value=request_mac)
        self.assertIsNone(request["payload"]["manifestHash"])
        digest = manifest_hash(self.manifest)
        response_body, response_mac = build_message(
            secret=self.secret, message_type="poll_response", direction="pc_to_phone", pair_id=self.pair_id,
            sequence=1, nonce=bytes.fromhex("2030405060708090a0b0c0d0e0f00010"),
            payload={"pcTimeUtc": "2026-12-19T12:00:00Z", "zoneId": "Asia/Damascus", "dayId": "2026-12-19",
                     "manifestHash": digest, "manifest": self.manifest, "tasks": [{"id": "focus", "state": "locked"}]},
        )
        response = parse_and_verify(secret=self.secret, body=response_body, signature_value=response_mac)
        self.assertEqual(manifest_hash(response["payload"]["manifest"]), digest)
        ack_body, ack_mac = build_message(
            secret=self.secret, message_type="ack", direction="phone_to_pc", pair_id=self.pair_id,
            sequence=2, nonce=bytes.fromhex("30405060708090a0b0c0d0e0f0001020"),
            payload={"manifestHash": digest, "ackSequence": response["sequence"]},
        )
        ack = parse_and_verify(secret=self.secret, body=ack_body, signature_value=ack_mac)
        self.assertEqual(ack["payload"]["ackSequence"], 1)

    def test_no_plan_response_cannot_become_empty_manifest_or_exemption(self) -> None:
        response_body, response_mac = build_message(
            secret=self.secret, message_type="poll_response", direction="pc_to_phone", pair_id=self.pair_id,
            sequence=1, nonce=self.nonce,
            payload={"pcTimeUtc": "2026-12-19T12:00:00Z", "zoneId": "Asia/Damascus", "dayId": "2026-12-19",
                     "manifestHash": None, "manifest": None, "tasks": []},
        )
        response = parse_and_verify(secret=self.secret, body=response_body, signature_value=response_mac)
        self.assertIsNone(response["payload"]["manifest"])
        self.assertIsNone(response["payload"]["manifestHash"])
        self.assertEqual(response["payload"]["tasks"], [])
        with self.assertRaises(ValueError):
            manifest_hash({**self.manifest, "tasks": []})

    def test_response_and_ack_bind_manifest(self) -> None:
        digest = manifest_hash(self.manifest)
        response_body, response_mac = build_message(
            secret=self.secret, message_type="poll_response", direction="pc_to_phone", pair_id=self.pair_id,
            sequence=7, nonce=bytes.fromhex("2030405060708090a0b0c0d0e0f00010"),
            payload={"pcTimeUtc": "2026-12-19T12:00:00Z", "zoneId": "Asia/Damascus", "dayId": "2026-12-19",
                     "manifestHash": digest, "manifest": None, "tasks": [{"id": "focus", "state": "completed"}]},
        )
        response = parse_and_verify(secret=self.secret, body=response_body, signature_value=response_mac)
        self.assertTrue(response_day_matches(response=response, expected_manifest_hash=digest, expected_day_id="2026-12-19"))
        self.assertFalse(response_day_matches(response=response, expected_manifest_hash="wrong", expected_day_id="2026-12-19"))

    def test_replay_ledger_persists_nonce_and_sequence_rules(self) -> None:
        ledger = ReplayLedger(nonce_ttl_seconds=10, max_nonces=2)
        ledger.accept(pair_id=self.pair_id, direction="phone_to_pc", nonce=self.nonce, sequence=1, now=100)
        with self.assertRaisesRegex(ValueError, "replayed nonce"):
            ledger.accept(pair_id=self.pair_id, direction="phone_to_pc", nonce=self.nonce, sequence=2, now=101)
        with self.assertRaisesRegex(ValueError, "old sequence"):
            ledger.accept(pair_id=self.pair_id, direction="phone_to_pc", nonce=b"x" * 16, sequence=1, now=101)
        ledger.accept(pair_id=self.pair_id, direction="pc_to_phone", nonce=b"y" * 16, sequence=1, now=101)
        ledger.accept(pair_id=self.pair_id, direction="phone_to_pc", nonce=b"z" * 16, sequence=2, now=111)

    def test_repair_uses_new_pair_generation_without_changing_manifest(self) -> None:
        old_pair_id = self.pair_id
        new_pair_id = bytes.fromhex("ffeeddccbbaa99887766554433221100")
        self.assertNotEqual(old_pair_id, new_pair_id)
        self.assertEqual(manifest_hash(self.manifest), manifest_hash(dict(self.manifest)))


if __name__ == "__main__":
    unittest.main(verbosity=2)
