import argparse
import asyncio
import time
import re
from pathlib import Path

from PIL import Image
from dataclasses import dataclass
from typing import Optional

from bleak import BleakClient, BleakScanner

SERVICE_UUID = "b2d14f6c-6d6a-4f1a-9b6f-0d2f2f3b4001"
COMMAND_RX_UUID = "b2d14f6c-6d6a-4f1a-9b6f-0d2f2f3b4002"
RESPONSE_TX_UUID = "b2d14f6c-6d6a-4f1a-9b6f-0d2f2f3b4003"
DISPLAY_STATE_UUID = "b2d14f6c-6d6a-4f1a-9b6f-0d2f2f3b4004"
DEFAULT_NAME_PREFIX = "SOLUM-"
DEFAULT_TIMEOUT = 8.0
DEFAULT_RESPONSE_TIMEOUT = 8.0
BITMAP_WIDTH = 360
BITMAP_HEIGHT = 184
BITMAP_PACKED_LEN = (BITMAP_WIDTH * BITMAP_HEIGHT) // 4
BITMAP_CHUNK_SIZE = 72

CMD_PING = 0x01
CMD_GET_INFO = 0x02
CMD_SET_TEST_MODE = 0x03
CMD_SET_TEXT = 0x04
CMD_GET_TEXT = 0x05
CMD_REBOOT = 0x06
CMD_SET_STATUS_CARD = 0x07
CMD_BITMAP_BEGIN = 0x08
CMD_BITMAP_CHUNK = 0x09
CMD_BITMAP_COMMIT = 0x0A
CMD_BITMAP_CLEAR = 0x0B

STATUS_NAMES = {
    0x00: "OK",
    0x01: "UNKNOWN_CMD",
    0x02: "INVALID_LENGTH",
    0x03: "INVALID_STATE",
    0x04: "NOT_SUPPORTED_YET",
    0x05: "INTERNAL_ERROR",
}

STATUS_CARD_THEMES = {
    "normal": 0x00,
    "warn": 0x01,
    "critical": 0x02,
}

TEST_MODE_VALUES = {
    "normal": 0x00,
    "black": 0x01,
    "white": 0x02,
    "red": 0x03,
    "yellow": 0x04,
    "demo": 0x05,
}


@dataclass
class ProtocolResponse:
    cmd_id: int
    seq: int
    status: int
    payload: bytes

    @property
    def status_name(self) -> str:
        return STATUS_NAMES.get(self.status, f"0x{self.status:02X}")


def build_request(cmd_id: int, seq: int, payload: bytes = b"") -> bytes:
    if len(payload) > 0xFFFF:
        raise ValueError("Payload je moc dlouhy.")
    return bytes([cmd_id, seq, len(payload) & 0xFF, (len(payload) >> 8) & 0xFF]) + payload


def parse_response(data: bytes) -> ProtocolResponse:
    if len(data) < 5:
        raise ValueError(f"Prilis kratka odpoved: {data.hex(' ')}")
    payload_len = data[3] | (data[4] << 8)
    payload = data[5:]
    if len(payload) != payload_len:
        raise ValueError(f"Nesedi delka payloadu: cekano {payload_len}, prislo {len(payload)}")
    return ProtocolResponse(cmd_id=data[0], seq=data[1], status=data[2], payload=payload)


def parse_info_payload(payload: bytes) -> dict:
    if len(payload) != 11:
        raise ValueError(f"GET_INFO vratil neocekavanou delku {len(payload)}")
    capabilities = int.from_bytes(payload[4:8], "little")
    battery_mv = int.from_bytes(payload[8:10], "little")
    return {
        "protocol_version": payload[0],
        "fw_version": f"{payload[1]}.{payload[2]}.{payload[3]}",
        "capabilities": f"0x{capabilities:08X}",
        "battery_mv": battery_mv,
        "display_state": payload[10],
    }


async def discover_devices(timeout: float) -> list:
    devices = await BleakScanner.discover(timeout=timeout, return_adv=True)
    rows = []
    for address, (device, adv) in devices.items():
        service_uuids = [u.lower() for u in (adv.service_uuids or [])]
        rows.append({
            "address": address,
            "name": device.name or "<bez jmena>",
            "rssi": adv.rssi,
            "service_match": SERVICE_UUID in service_uuids,
            "uuids": service_uuids,
        })
    rows.sort(key=lambda item: (not item["service_match"], not item["name"].startswith(DEFAULT_NAME_PREFIX), -(item["rssi"] or -999)))
    return rows


async def resolve_device(target: Optional[str], timeout: float) -> str:
    normalized = (target or "").strip().lower()
    if normalized and re.fullmatch(r"[0-9a-f]{2}(?::[0-9a-f]{2}){5}", normalized):
        return normalized.upper()

    devices = await BleakScanner.discover(timeout=timeout)

    for device in devices:
        name = (device.name or "").strip()
        address = (device.address or "").strip()
        if normalized:
            if normalized == name.lower() or normalized == address.lower():
                return address
            if name.lower().startswith(normalized):
                return address
        else:
            if name.startswith(DEFAULT_NAME_PREFIX):
                return address

    raise RuntimeError("Nepodarilo se najit cilove BLE zarizeni. Zkuste nejdriv prikaz scan.")


async def resolve_device_object(target: str, timeout: float):
    normalized = (target or "").strip().lower()
    devices = await BleakScanner.discover(timeout=timeout)

    for device in devices:
        name = (device.name or "").strip()
        address = (device.address or "").strip()
        if normalized:
            if normalized == name.lower() or normalized == address.lower():
                return device
            if name.lower().startswith(normalized):
                return device
        else:
            if name.startswith(DEFAULT_NAME_PREFIX):
                return device

    raise RuntimeError("Nepodarilo se najit cilove BLE zarizeni. Zkuste nejdriv prikaz scan.")


class SolumClient:
    def __init__(self, address: str, response_timeout: float, use_cached_services: bool = False) -> None:
        self.address = address
        self.response_timeout = response_timeout
        self.use_cached_services = use_cached_services
        self._queue: asyncio.Queue[bytes] = asyncio.Queue()
        self._seq = 1

    def _next_seq(self) -> int:
        seq = self._seq
        self._seq = (self._seq + 1) & 0xFF
        if self._seq == 0:
            self._seq = 1
        return seq

    def _notification_handler(self, _: int, data: bytearray) -> None:
        self._queue.put_nowait(bytes(data))

    async def __aenter__(self) -> "SolumClient":
        self.client = BleakClient(
            self.address,
            timeout=self.response_timeout,
            winrt={"use_cached_services": self.use_cached_services},
        )
        await asyncio.wait_for(self.client.connect(), timeout=self.response_timeout)
        await self.client.start_notify(RESPONSE_TX_UUID, self._notification_handler)
        return self

    async def __aexit__(self, exc_type, exc, tb) -> None:
        try:
            if getattr(self, "client", None) and self.client.is_connected:
                await self.client.stop_notify(RESPONSE_TX_UUID)
        except Exception:
            pass
        if getattr(self, "client", None) and self.client.is_connected:
            await self.client.disconnect()

    async def send_command(self, cmd_id: int, payload: bytes = b"") -> ProtocolResponse:
        seq = self._next_seq()
        while not self._queue.empty():
            self._queue.get_nowait()
        request = build_request(cmd_id, seq, payload)
        await self.client.write_gatt_char(COMMAND_RX_UUID, request, response=True)

        while True:
            raw = await asyncio.wait_for(self._queue.get(), timeout=self.response_timeout)
            response = parse_response(raw)
            if response.seq == seq and response.cmd_id == cmd_id:
                return response

    async def read_display_state(self) -> int:
        raw = await self.client.read_gatt_char(DISPLAY_STATE_UUID)
        if len(raw) != 1:
            raise RuntimeError(f"Display State ma neocekavanou delku: {raw.hex(' ')}")
        return raw[0]


async def cmd_scan(args: argparse.Namespace) -> int:
    devices = await discover_devices(args.timeout)
    if not devices:
        print("Nenalezena zadna BLE zarizeni.")
        return 1

    print("Nalezena BLE zarizeni:")
    for item in devices:
        marker = "*" if item["service_match"] or item["name"].startswith(DEFAULT_NAME_PREFIX) else " "
        print(f"{marker} {item['name']:<18} {item['address']} RSSI={item['rssi']}")
        if args.verbose and item["uuids"]:
            print(f"    UUIDs: {', '.join(item['uuids'])}")
    return 0


async def cmd_inspect(args: argparse.Namespace) -> int:
    address = await resolve_device(args.device, args.scan_timeout)
    async with BleakClient(address, timeout=args.response_timeout, winrt={"use_cached_services": False}) as client:
        print(f"Adresa: {address}")
        print(f"Connected: {client.is_connected}")
        found = False
        for service in client.services:
            print(f"service {service.uuid}")
            if service.uuid.lower() == SERVICE_UUID:
                found = True
            for char in service.characteristics:
                props = ', '.join(char.properties)
                print(f"  char {char.uuid} [{props}]")
        if found:
            print("SOLUM service nalezena.")
            return 0
        print("SOLUM service na tomto zarizeni neni.")
        return 3


async def cmd_info(args: argparse.Namespace) -> int:
    address = await resolve_device(args.device, args.scan_timeout)
    async with SolumClient(address, args.response_timeout) as client:
        response = await client.send_command(CMD_GET_INFO)
        if response.status != 0:
            print(f"GET_INFO selhal: {response.status_name}")
            return 2
        info = parse_info_payload(response.payload)
        display_state = await client.read_display_state()

    print(f"Adresa: {address}")
    for key, value in info.items():
        print(f"{key}: {value}")
    print(f"display_state_char: {display_state}")
    return 0


async def cmd_ping(args: argparse.Namespace) -> int:
    address = await resolve_device(args.device, args.scan_timeout)
    payload = args.payload.encode("utf-8") if args.payload else b""
    async with SolumClient(address, args.response_timeout) as client:
        response = await client.send_command(CMD_PING, payload)
    print(f"Adresa: {address}")
    print(f"Status: {response.status_name}")
    print(f"Payload hex: {response.payload.hex(' ')}")
    if response.payload:
        try:
            print(f"Payload text: {response.payload.decode('utf-8')}")
        except UnicodeDecodeError:
            pass
    return 0 if response.status == 0 else 2


async def cmd_set_text(args: argparse.Namespace) -> int:
    address = await resolve_device(args.device, args.scan_timeout)
    payload = args.text.encode("utf-8")
    async with SolumClient(address, args.response_timeout) as client:
        response = await client.send_command(CMD_SET_TEXT, payload)
    print(f"Adresa: {address}")
    print(f"Status: {response.status_name}")
    return 0 if response.status == 0 else 2


async def cmd_set_status_card(args: argparse.Namespace) -> int:
    address = await resolve_device(args.device, args.scan_timeout)
    title_bytes = args.title.encode("utf-8")
    value_bytes = args.value.encode("utf-8")
    if len(title_bytes) == 0 or len(title_bytes) > 24:
        raise ValueError("Title musi mit 1-24 bajtu.")
    if len(value_bytes) == 0 or len(value_bytes) > 12:
        raise ValueError("Value musi mit 1-12 bajtu.")
    payload = bytes([STATUS_CARD_THEMES[args.theme], len(title_bytes), len(value_bytes)]) + title_bytes + value_bytes
    async with SolumClient(address, args.response_timeout) as client:
        response = await client.send_command(CMD_SET_STATUS_CARD, payload)
        display_state = await client.read_display_state()
    print(f"Adresa: {address}")
    print(f"Status: {response.status_name}")
    print(f"Display State: {display_state}")
    return 0 if response.status == 0 else 2


def quantize_bitmap_image(image_path: str) -> bytes:
    image = Image.open(Path(image_path)).convert('RGB')
    if image.size != (BITMAP_WIDTH, BITMAP_HEIGHT):
        image = image.resize((BITMAP_WIDTH, BITMAP_HEIGHT))

    packed = bytearray(BITMAP_PACKED_LEN)
    palette = (
        (0x00, (16, 16, 16)),
        (0x01, (247, 244, 234)),
        (0x02, (224, 177, 0)),
        (0x03, (178, 34, 34)),
    )
    physical_width = 184
    physical_height = 360
    bytes_per_line = physical_width // 4

    def nearest_pixel(rgb):
        r, g, b = rgb
        return min(
            palette,
            key=lambda item: (r - item[1][0]) ** 2 + (g - item[1][1]) ** 2 + (b - item[1][2]) ** 2,
        )[0]

    for physical_y in range(physical_height):
        for group in range(bytes_per_line):
            value = 0
            for pixel_index in range(4):
                physical_x = group * 4 + pixel_index
                logical_x = physical_y
                logical_y = physical_x
                pixel = nearest_pixel(image.getpixel((logical_x, logical_y)))
                value = (value << 2) | (pixel & 0x03)
            packed[physical_y * bytes_per_line + group] = value
    return bytes(packed)


async def cmd_set_stock_card(args: argparse.Namespace) -> int:
    if args.pizzas <= 2:
        theme = "critical"
    elif args.pizzas <= 5:
        theme = "warn"
    else:
        theme = "normal"

    synthetic_args = argparse.Namespace(
        device=args.device,
        scan_timeout=args.scan_timeout,
        response_timeout=args.response_timeout,
        title=args.name,
        value=str(args.pizzas),
        theme=theme,
    )
    return await cmd_set_status_card(synthetic_args)


async def cmd_set_bitmap(args: argparse.Namespace) -> int:
    address = await resolve_device(args.device, args.scan_timeout)
    bitmap = quantize_bitmap_image(args.image)
    begin_payload = (
        BITMAP_WIDTH.to_bytes(2, 'little') +
        BITMAP_HEIGHT.to_bytes(2, 'little') +
        len(bitmap).to_bytes(2, 'little') +
        bytes([0x01])
    )
    async with SolumClient(address, args.response_timeout) as client:
        response = await client.send_command(CMD_BITMAP_BEGIN, begin_payload)
        if response.status != 0:
            print(f"Adresa: {address}")
            print(f"Status: {response.status_name}")
            return 2
        chunks = 0
        for offset in range(0, len(bitmap), BITMAP_CHUNK_SIZE):
            chunk = bitmap[offset:offset + BITMAP_CHUNK_SIZE]
            payload = offset.to_bytes(2, 'little') + chunk
            response = await client.send_command(CMD_BITMAP_CHUNK, payload)
            if response.status != 0:
                print(f"Adresa: {address}")
                print(f"Chunk error @ {offset}: {response.status_name}")
                return 2
            chunks += 1
        response = await client.send_command(CMD_BITMAP_COMMIT)
        if response.status != 0:
            print(f"Adresa: {address}")
            print(f"Commit status: {response.status_name}")
            return 2
        display_state = await client.read_display_state()
    print(f"Adresa: {address}")
    print(f"Status: {response.status_name}")
    print(f"Bitmap bytes: {len(bitmap)}")
    print(f"Chunks: {chunks}")
    print(f"Display State: {display_state}")
    return 0


async def cmd_clear_bitmap(args: argparse.Namespace) -> int:
    address = await resolve_device(args.device, args.scan_timeout)
    async with SolumClient(address, args.response_timeout) as client:
        response = await client.send_command(CMD_BITMAP_CLEAR)
        display_state = await client.read_display_state()
    print(f"Adresa: {address}")
    print(f"Status: {response.status_name}")
    print(f"Display State: {display_state}")
    return 0 if response.status == 0 else 2


async def cmd_get_text(args: argparse.Namespace) -> int:
    address = await resolve_device(args.device, args.scan_timeout)
    async with SolumClient(address, args.response_timeout) as client:
        response = await client.send_command(CMD_GET_TEXT)
    print(f"Adresa: {address}")
    print(f"Status: {response.status_name}")
    if response.status == 0:
        try:
            print(f"Text: {response.payload.decode('utf-8')}")
        except UnicodeDecodeError:
            print(f"Text hex: {response.payload.hex(' ')}")
    return 0 if response.status == 0 else 2


async def cmd_test_mode(args: argparse.Namespace) -> int:
    address = await resolve_device(args.device, args.scan_timeout)
    payload = bytes([TEST_MODE_VALUES[args.mode]])
    async with SolumClient(address, args.response_timeout) as client:
        response = await client.send_command(CMD_SET_TEST_MODE, payload)
        display_state = await client.read_display_state()
    print(f"Adresa: {address}")
    print(f"Status: {response.status_name}")
    print(f"Display State: {display_state}")
    return 0 if response.status == 0 else 2


async def cmd_reboot(args: argparse.Namespace) -> int:
    address = await resolve_device(args.device, args.scan_timeout)
    async with SolumClient(address, args.response_timeout) as client:
        response = await client.send_command(CMD_REBOOT, b"\xA5")
    print(f"Adresa: {address}")
    print(f"Status: {response.status_name}")
    return 0 if response.status == 0 else 2


def build_parser() -> argparse.ArgumentParser:
    parser = argparse.ArgumentParser(description="BLE hub v0 pro SOLUM BG22 stitky")
    parser.add_argument("--scan-timeout", type=float, default=DEFAULT_TIMEOUT, help="Doba BLE scanu v sekundach")
    parser.add_argument("--response-timeout", type=float, default=DEFAULT_RESPONSE_TIMEOUT, help="Timeout na odpoved notifikace")

    subparsers = parser.add_subparsers(dest="command", required=True)

    scan_parser = subparsers.add_parser("scan", help="Vyhleda BLE stitky")
    scan_parser.add_argument("--timeout", type=float, default=DEFAULT_TIMEOUT, help="Doba BLE scanu v sekundach")
    scan_parser.add_argument("--verbose", action="store_true", help="Vypise i UUID sluzeb")
    scan_parser.set_defaults(handler=cmd_scan)

    for name, handler in (("inspect", cmd_inspect), ("info", cmd_info), ("ping", cmd_ping), ("set-text", cmd_set_text), ("set-status-card", cmd_set_status_card), ("set-stock-card", cmd_set_stock_card), ("set-bitmap", cmd_set_bitmap), ("clear-bitmap", cmd_clear_bitmap), ("get-text", cmd_get_text), ("test-mode", cmd_test_mode), ("reboot", cmd_reboot)):
        sub = subparsers.add_parser(name)
        sub.add_argument("--device", help="BLE adresa nebo jmeno, napr. SOLUM-1234")
        sub.set_defaults(handler=handler)

    ping_parser = subparsers.choices["ping"]
    ping_parser.add_argument("--payload", default="", help="Text k odeslani v PING")

    set_text_parser = subparsers.choices["set-text"]
    set_text_parser.add_argument("text", help="Text do interniho bufferu stitku")

    status_parser = subparsers.choices["set-status-card"]
    status_parser.add_argument("--title", required=True, help="Nadpis karty")
    status_parser.add_argument("--value", required=True, help="Hlavni hodnota")
    status_parser.add_argument("--theme", required=True, choices=sorted(STATUS_CARD_THEMES.keys()), help="Barevny theme")

    stock_parser = subparsers.choices["set-stock-card"]
    stock_parser.add_argument("--name", required=True, help="Nazev suroviny")
    stock_parser.add_argument("--pizzas", required=True, type=int, help="Kolik pizz jeste lze pripravit")

    bitmap_parser = subparsers.choices["set-bitmap"]
    bitmap_parser.add_argument("--image", required=True, help="Cesta k PNG/JPG bitmapovemu layoutu 360x184")

    test_mode_parser = subparsers.choices["test-mode"]
    test_mode_parser.add_argument("mode", choices=sorted(TEST_MODE_VALUES.keys()))

    return parser


async def async_main() -> int:
    parser = build_parser()
    args = parser.parse_args()
    return await args.handler(args)


def main() -> int:
    retryable_markers = (
        "was not found",
        "Characteristic",
        "Device with address",
        "Unreachable",
    )

    for attempt in range(1, 4):
        try:
            return asyncio.run(async_main())
        except KeyboardInterrupt:
            print("Preruseno uzivatelem.")
            return 130
        except Exception as exc:
            message = str(exc)
            if attempt < 3 and any(marker in message for marker in retryable_markers):
                print(f"Docasna BLE chyba, opakuji pokus {attempt}/3: {message}")
                time.sleep(3)
                continue
            print(f"Chyba: {exc}")
            return 1


if __name__ == "__main__":
    raise SystemExit(main())
