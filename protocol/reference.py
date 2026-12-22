"""Dependency-free PROTOCOL_V1 reference helpers used by deterministic CI tests."""

from __future__ import annotations

import base64
import hashlib
import hmac
import json
import re
from dataclasses import dataclass
from datetime import datetime
from typing import Any, Mapping
from zoneinfo import ZoneInfo

PROTOCOL_VERSION = 1
NONCE_BYTES = 16
PAIR_ID_BYTES = 16
SECRET_BYTES = 32
MAX_SEQUENCE = (1 << 64) - 1
MAX_BODY_BYTES = 64 * 1024
MAX_PAYLOAD_BYTES = 48 * 1024
_B64_RE = re.compile(r"^[A-Za-z0-9_-]+$")


def b64u_encode(value: bytes) -> str:
    return base64.urlsafe_b64encode(value).decode("ascii").rstrip("=")


def b64u_decode(value: str, *, expected_bytes: int | None = None) -> bytes:
    if not isinstance(value, str) or not value or not _B64_RE.fullmatch(value):
        raise ValueError("invalid base64url value")
    try:
        decoded = base64.urlsafe_b64decode(value + "=" * (-len(value) % 4))
    except Exception as exc:  # pragma: no cover - implementation-specific decoder error
        raise ValueError("invalid base64url value") from exc
    if expected_bytes is not None and len(decoded) != expected_bytes:
        raise ValueError(f"expected {expected_bytes} bytes")
    return decoded


def _validate_json_value(value: Any) -> None:
    if value is None or isinstance(value, (str, bool, int)):
        if isinstance(value, int) and not isinstance(value, bool) and abs(value) > MAX_SEQUENCE:
            raise ValueError("integer is outside protocol range")
        return
    if isinstance(value, float):
        raise ValueError("floating point values are not allowed")
    if isinstance(value, list):
        for item in value:
            _validate_json_value(item)
        return
    if isinstance(value, dict):
        if any(not isinstance(key, str) for key in value):
            raise ValueError("object keys must be strings")
        for key in value:
            _validate_json_value(value[key])
        return
    raise ValueError(f"unsupported JSON value: {type(value).__name__}")


def canonical_json_bytes(value: Mapping[str, Any] | list[Any]) -> bytes:
    """Return compact, sorted UTF-8 JSON bytes used for manifests and payloads."""

    _validate_json_value(value)
    return json.dumps(
        value,
        ensure_ascii=False,
        allow_nan=False,
        sort_keys=True,
        separators=(",", ":"),
    ).encode("utf-8")


def day_id(pc_time_utc: datetime, zone_id: str) -> str:
    if pc_time_utc.tzinfo is None:
        raise ValueError("pc_time_utc must be timezone-aware")
    try:
        zone = ZoneInfo(zone_id)
    except Exception as exc:
        raise ValueError("zone_id must be a valid IANA timezone") from exc
    return pc_time_utc.astimezone(zone).date().isoformat()


def validate_frozen_manifest(manifest: Mapping[str, Any]) -> None:
    """Validate the immutable day snapshot before hashing or applying it."""
    if not isinstance(manifest, dict) or set(manifest) != {"dayId", "zoneId", "tasks", "policy"}:
        raise ValueError("manifest must contain only dayId, zoneId, tasks, and policy")
    if not isinstance(manifest["dayId"], str) or not re.fullmatch(r"\d{4}-\d{2}-\d{2}", manifest["dayId"]):
        raise ValueError("manifest dayId is invalid")
    if not isinstance(manifest["zoneId"], str):
        raise ValueError("manifest zoneId is invalid")
    try:
        ZoneInfo(manifest["zoneId"])
    except Exception as exc:
        raise ValueError("manifest zoneId must be a valid IANA timezone") from exc
    if not isinstance(manifest["policy"], dict):
        raise ValueError("manifest policy must be an object")
    tasks = manifest["tasks"]
    if not isinstance(tasks, list) or not tasks:
        raise ValueError("manifest must contain at least one task")
    required_count = 0
    ids: set[str] = set()
    ordinals: set[int] = set()
    for task in tasks:
        if not isinstance(task, dict) or set(task) != {"id", "parentId", "required", "ordinal"}:
            raise ValueError("manifest task contains mutable or unknown fields")
        task_id = task["id"]
        parent_id = task["parentId"]
        ordinal = task["ordinal"]
        if not isinstance(task_id, str) or not task_id or task_id in ids:
            raise ValueError("manifest task ids must be unique non-empty strings")
        if parent_id is not None and (not isinstance(parent_id, str) or not parent_id):
            raise ValueError("manifest parentId must be a string or null")
        if not isinstance(task["required"], bool):
            raise ValueError("manifest required must be boolean")
        if task["required"]:
            required_count += 1
        if not isinstance(ordinal, int) or isinstance(ordinal, bool) or ordinal < 0 or ordinal in ordinals:
            raise ValueError("manifest ordinals must be unique non-negative integers")
        ids.add(task_id)
        ordinals.add(ordinal)
    if not 1 <= required_count <= 5:
        raise ValueError("manifest must contain between one and five required tasks")
    for task in tasks:
        if task["parentId"] is not None and task["parentId"] not in ids:
            raise ValueError("manifest parentId must reference a task")


def manifest_hash(manifest: Mapping[str, Any]) -> str:
    """Hash the exact canonical immutable manifest bytes."""
    validate_frozen_manifest(manifest)
    return b64u_encode(hashlib.sha256(canonical_json_bytes(manifest)).digest())


def _message_bytes(message: Mapping[str, Any]) -> bytes:
    return canonical_json_bytes(message)


def signature(secret: bytes, direction: str, body_bytes: bytes) -> str:
    if len(secret) != SECRET_BYTES:
        raise ValueError("pair secret must be 32 bytes")
    if direction not in {"phone_to_pc", "pc_to_phone"}:
        raise ValueError("invalid direction")
    signing_input = b"COV1\x00" + direction.encode("ascii") + b"\x00" + body_bytes
    return b64u_encode(hmac.new(secret, signing_input, hashlib.sha256).digest())


def build_message(
    *,
    secret: bytes,
    message_type: str,
    direction: str,
    pair_id: bytes,
    sequence: int,
    nonce: bytes,
    payload: Mapping[str, Any],
) -> tuple[bytes, str]:
    if len(pair_id) != PAIR_ID_BYTES:
        raise ValueError("pair id must be 16 bytes")
    if len(nonce) != NONCE_BYTES:
        raise ValueError("nonce must be 16 bytes")
    if not isinstance(sequence, int) or isinstance(sequence, bool) or not 1 <= sequence <= MAX_SEQUENCE:
        raise ValueError("sequence must be an unsigned 64-bit integer greater than zero")
    if message_type not in {"poll_request", "poll_response", "ack", "error"}:
        raise ValueError("invalid message type")
    if direction not in {"phone_to_pc", "pc_to_phone"}:
        raise ValueError("invalid direction")
    message = {
        "direction": direction,
        "messageType": message_type,
        "nonce": b64u_encode(nonce),
        "pairId": b64u_encode(pair_id),
        "payload": dict(payload),
        "sequence": sequence,
        "version": PROTOCOL_VERSION,
    }
    body = _message_bytes(message)
    return body, signature(secret, direction, body)


def parse_and_verify(*, secret: bytes, body: bytes, signature_value: str) -> dict[str, Any]:
    if (
        not isinstance(body, bytes)
        or not body
        or len(body) > MAX_BODY_BYTES
        or body.startswith(b"\xef\xbb\xbf")
    ):
        raise ValueError("body must be UTF-8 bytes without a BOM")
    def reject_duplicates(pairs: list[tuple[str, Any]]) -> dict[str, Any]:
        result: dict[str, Any] = {}
        for key, value in pairs:
            if key in result:
                raise ValueError("duplicate JSON object key")
            result[key] = value
        return result

    try:
        parsed = json.loads(body.decode("utf-8"), object_pairs_hook=reject_duplicates)
    except (UnicodeDecodeError, json.JSONDecodeError, ValueError) as exc:
        raise ValueError("body is not valid UTF-8 JSON") from exc
    if not isinstance(parsed, dict):
        raise ValueError("message must be a JSON object")
    required = {"version", "messageType", "direction", "pairId", "sequence", "nonce", "payload"}
    if set(parsed) != required:
        raise ValueError("message fields do not match the protocol")
    if parsed["version"] != PROTOCOL_VERSION:
        raise ValueError("unsupported protocol version")
    if parsed["messageType"] not in {"poll_request", "poll_response", "ack", "error"}:
        raise ValueError("invalid message type")
    direction = parsed["direction"]
    if direction not in {"phone_to_pc", "pc_to_phone"}:
        raise ValueError("invalid direction")
    b64u_decode(parsed["pairId"], expected_bytes=PAIR_ID_BYTES)
    b64u_decode(parsed["nonce"], expected_bytes=NONCE_BYTES)
    sequence = parsed["sequence"]
    if not isinstance(sequence, int) or isinstance(sequence, bool) or not 1 <= sequence <= MAX_SEQUENCE:
        raise ValueError("invalid sequence")
    if not isinstance(parsed["payload"], dict):
        raise ValueError("payload must be an object")
    if canonical_json_bytes(parsed) != body:
        raise ValueError("body is not canonical JSON")
    # The signature covers the original bytes exactly. Canonical JSON is required for
    # newly generated messages, while verification never reserializes the body.
    expected = signature(secret, direction, body)
    if not hmac.compare_digest(expected, signature_value):
        raise ValueError("signature mismatch")
    if len(canonical_json_bytes(parsed["payload"])) > MAX_PAYLOAD_BYTES:
        raise ValueError("payload exceeds the 48 KiB protocol limit")
    return parsed


@dataclass
class ReplayLedger:
    """Persistent-state model for nonce and sequence acceptance."""

    nonce_ttl_seconds: int = 48 * 60 * 60
    max_nonces: int = 8192

    def __post_init__(self) -> None:
        self._nonces: dict[tuple[bytes, str, bytes], int] = {}
        self._last_sequence: dict[tuple[bytes, str], int] = {}

    def accept(self, *, pair_id: bytes, direction: str, nonce: bytes, sequence: int, now: int) -> None:
        if len(pair_id) != PAIR_ID_BYTES or len(nonce) != NONCE_BYTES:
            raise ValueError("invalid pair id or nonce")
        if direction not in {"phone_to_pc", "pc_to_phone"}:
            raise ValueError("invalid direction")
        if not 1 <= sequence <= MAX_SEQUENCE:
            raise ValueError("invalid sequence")
        self._purge(now)
        nonce_key = (pair_id, direction, nonce)
        if nonce_key in self._nonces:
            raise ValueError("replayed nonce")
        sequence_key = (pair_id, direction)
        last = self._last_sequence.get(sequence_key, 0)
        if sequence <= last:
            raise ValueError("old sequence")
        if len(self._nonces) >= self.max_nonces:
            raise ValueError("replay ledger is full")
        # Callers persist this state atomically before applying the payload.
        self._nonces[nonce_key] = now
        self._last_sequence[sequence_key] = sequence

    def _purge(self, now: int) -> None:
        expired = [key for key, accepted_at in self._nonces.items() if now - accepted_at >= self.nonce_ttl_seconds]
        for key in expired:
            del self._nonces[key]


def response_day_matches(*, response: Mapping[str, Any], expected_manifest_hash: str, expected_day_id: str) -> bool:
    payload = response.get("payload")
    return (
        isinstance(payload, dict)
        and payload.get("dayId") == expected_day_id
        and payload.get("manifestHash") == expected_manifest_hash
    )


__all__ = [
    "ReplayLedger",
    "build_message",
    "canonical_json_bytes",
    "day_id",
    "manifest_hash",
    "validate_frozen_manifest",
    "parse_and_verify",
    "response_day_matches",
    "signature",
    "b64u_decode",
    "b64u_encode",
]
