import argparse
import asyncio
from pathlib import Path

from bleak import BleakClient
from PIL import Image, ImageDraw, ImageFont


COMMAND_RX_UUID = "b2d14f6c-6d6a-4f1a-9b6f-0d2f2f3b4002"
RESPONSE_TX_UUID = "b2d14f6c-6d6a-4f1a-9b6f-0d2f2f3b4003"
DISPLAY_STATE_UUID = "b2d14f6c-6d6a-4f1a-9b6f-0d2f2f3b4004"

CMD_BITMAP_BEGIN = 0x08
CMD_BITMAP_CHUNK = 0x09
CMD_BITMAP_COMMIT = 0x0A

LOGICAL_WIDTH = 480
LOGICAL_HEIGHT = 800
PHYSICAL_WIDTH = 800
PHYSICAL_HEIGHT = 480
PACKED_LEN = (LOGICAL_WIDTH * LOGICAL_HEIGHT) // 4
CHUNK_SIZE = 76

PALETTE = (
    (0x00, (16, 16, 16)),
    (0x01, (247, 244, 234)),
    (0x02, (226, 176, 0)),
    (0x03, (184, 34, 34)),
)


class ProtocolError(RuntimeError):
    pass


class SolumClient:
    def __init__(self, address: str, response_timeout: float, use_cached_services: bool = False) -> None:
        self.address = address
        self.response_timeout = response_timeout
        self.use_cached_services = use_cached_services
        self.queue: asyncio.Queue[bytes] = asyncio.Queue()
        self.seq = 1

    async def __aenter__(self):
        self.client = BleakClient(
            self.address,
            timeout=self.response_timeout,
            winrt={"use_cached_services": self.use_cached_services},
        )
        await asyncio.wait_for(self.client.connect(), timeout=self.response_timeout)
        await self.client.start_notify(RESPONSE_TX_UUID, self._on_response)
        return self

    async def __aexit__(self, exc_type, exc, tb):
        if getattr(self, "client", None) and self.client.is_connected:
            try:
                await self.client.stop_notify(RESPONSE_TX_UUID)
            except Exception:
                pass
            await self.client.disconnect()

    def _on_response(self, _sender, data: bytearray) -> None:
        self.queue.put_nowait(bytes(data))

    def _next_seq(self) -> int:
        value = self.seq
        self.seq = (self.seq + 1) & 0xFF
        if self.seq == 0:
            self.seq = 1
        return value

    async def command(self, cmd_id: int, payload: bytes = b"") -> bytes:
        seq = self._next_seq()
        while not self.queue.empty():
            self.queue.get_nowait()
        request = bytes([cmd_id, seq, len(payload) & 0xFF, (len(payload) >> 8) & 0xFF]) + payload
        await self.client.write_gatt_char(COMMAND_RX_UUID, request, response=True)

        while True:
            raw = await asyncio.wait_for(self.queue.get(), timeout=self.response_timeout)
            if len(raw) < 5:
                raise ProtocolError(f"short response: {raw.hex(' ')}")
            payload_len = raw[3] | (raw[4] << 8)
            if len(raw) != 5 + payload_len:
                raise ProtocolError(f"bad response length: {raw.hex(' ')}")
            if raw[0] != cmd_id or raw[1] != seq:
                continue
            if raw[2] != 0:
                raise ProtocolError(f"command 0x{cmd_id:02X} failed with status 0x{raw[2]:02X}")
            return raw[5:]

    async def display_state(self) -> int:
        raw = await self.client.read_gatt_char(DISPLAY_STATE_UUID)
        return raw[0]


def make_debug_image(path: Path) -> Image.Image:
    image = Image.new("RGB", (LOGICAL_WIDTH, LOGICAL_HEIGHT), (247, 244, 234))
    draw = ImageDraw.Draw(image)
    font = ImageFont.load_default()

    draw.rectangle((0, 0, LOGICAL_WIDTH - 1, LOGICAL_HEIGHT - 1), outline=(16, 16, 16), width=8)
    draw.rectangle((24, 24, 456, 156), fill=(16, 16, 16))
    draw.rectangle((24, 176, 456, 308), fill=(184, 34, 34))
    draw.rectangle((24, 328, 456, 460), fill=(226, 176, 0))
    draw.rectangle((24, 480, 456, 612), fill=(247, 244, 234), outline=(16, 16, 16), width=4)
    draw.rectangle((24, 632, 456, 776), fill=(16, 16, 16))

    labels = [
        ("BLACK", 196, 78, (247, 244, 234)),
        ("RED", 214, 230, (247, 244, 234)),
        ("YELLOW", 196, 382, (16, 16, 16)),
        ("WHITE", 202, 535, (16, 16, 16)),
        ("SOLUM BIG 0.3.3", 168, 694, (247, 244, 234)),
    ]
    for text, x, y, color in labels:
        draw.text((x, y), text, fill=color, font=font)

    path.parent.mkdir(parents=True, exist_ok=True)
    image.save(path)
    return image


def nearest_pixel(rgb) -> int:
    r, g, b = rgb
    return min(
        PALETTE,
        key=lambda item: (r - item[1][0]) ** 2 + (g - item[1][1]) ** 2 + (b - item[1][2]) ** 2,
    )[0]


def pack_big_panel(image: Image.Image) -> bytes:
    image = image.convert("RGB")
    if image.size != (LOGICAL_WIDTH, LOGICAL_HEIGHT):
        image = image.resize((LOGICAL_WIDTH, LOGICAL_HEIGHT))

    packed = bytearray(PACKED_LEN)
    bytes_per_line = PHYSICAL_WIDTH // 4
    for physical_y in range(PHYSICAL_HEIGHT):
        for group in range(bytes_per_line):
            value = 0
            for pixel_index in range(4):
                physical_x = group * 4 + pixel_index
                logical_x = physical_y
                logical_y = PHYSICAL_WIDTH - 1 - physical_x
                value = (value << 2) | (nearest_pixel(image.getpixel((logical_x, logical_y))) & 0x03)
            packed[physical_y * bytes_per_line + group] = value
    return bytes(packed)


async def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--device", required=True)
    parser.add_argument("--response-timeout", type=float, default=90.0)
    parser.add_argument("--image", default="preview_cards/big_panel_debug_0_3_3.png")
    args = parser.parse_args()

    image_path = Path(args.image)
    image = make_debug_image(image_path)
    bitmap = pack_big_panel(image)

    begin_payload = (
        LOGICAL_WIDTH.to_bytes(2, "little")
        + LOGICAL_HEIGHT.to_bytes(2, "little")
        + len(bitmap).to_bytes(4, "little")
        + bytes([0x01, 0x00, 0x00])
    )

    async with SolumClient(args.device, args.response_timeout) as client:
        await client.command(CMD_BITMAP_BEGIN, begin_payload)
        chunks = 0
        for offset in range(0, len(bitmap), CHUNK_SIZE):
            chunk = bitmap[offset:offset + CHUNK_SIZE]
            payload = offset.to_bytes(4, "little") + chunk
            await client.command(CMD_BITMAP_CHUNK, payload)
            chunks += 1
            if chunks % 100 == 0:
                print(f"chunks={chunks} offset={offset}")
        await client.command(CMD_BITMAP_COMMIT)
        state = await client.display_state()

    print(f"image={image_path}")
    print(f"bytes={len(bitmap)}")
    print(f"chunks={chunks}")
    print(f"display_state={state}")
    return 0


if __name__ == "__main__":
    raise SystemExit(asyncio.run(main()))
