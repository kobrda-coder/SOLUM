import argparse
import asyncio
from pathlib import Path

from bleak import BleakScanner
from PIL import Image

from send_big_panel_debug import (
    CHUNK_SIZE,
    CMD_BITMAP_BEGIN,
    CMD_BITMAP_CHUNK,
    CMD_BITMAP_COMMIT,
    LOGICAL_HEIGHT,
    LOGICAL_WIDTH,
    PHYSICAL_HEIGHT,
    PHYSICAL_WIDTH,
    SolumClient,
    pack_big_panel,
)


async def resolve_fresh_device(target: str, timeout: float):
    normalized = target.strip().lower()
    def matches(device, advertisement):
        name = (device.name or advertisement.local_name or "").strip().lower()
        address = (device.address or "").strip().lower()
        return normalized in (name, address)
    device = await BleakScanner.find_device_by_filter(matches, timeout=timeout)
    if device is None:
        raise TimeoutError(f"Device {target} did not advertise within {timeout:g}s")
    return device


def fit_landscape_image(path: Path, preview_path: Path | None, fit_mode: str, rotate_degrees: int, background: str = "white") -> Image.Image:
    source = Image.open(path).convert("RGBA")
    base = Image.new("RGBA", source.size, background)
    base.alpha_composite(source)
    source = base.convert("RGB")
    if rotate_degrees:
        if rotate_degrees == 90:
            source = source.transpose(Image.Transpose.ROTATE_90)
        elif rotate_degrees == 180:
            source = source.transpose(Image.Transpose.ROTATE_180)
        elif rotate_degrees == 270:
            source = source.transpose(Image.Transpose.ROTATE_270)
        else:
            raise ValueError("rotate musi byt 0, 90, 180 nebo 270")

    if fit_mode == "cover":
        scale = max(PHYSICAL_WIDTH / source.width, PHYSICAL_HEIGHT / source.height)
        size = (round(source.width * scale), round(source.height * scale))
        source = source.resize(size, Image.Resampling.LANCZOS)
        left = max(0, (source.width - PHYSICAL_WIDTH) // 2)
        top = max(0, (source.height - PHYSICAL_HEIGHT) // 2)
        canvas = source.crop((left, top, left + PHYSICAL_WIDTH, top + PHYSICAL_HEIGHT))
    else:
        source.thumbnail((PHYSICAL_WIDTH, PHYSICAL_HEIGHT), Image.Resampling.LANCZOS)
        canvas = Image.new("RGB", (PHYSICAL_WIDTH, PHYSICAL_HEIGHT), background)
        offset = ((PHYSICAL_WIDTH - source.width) // 2, (PHYSICAL_HEIGHT - source.height) // 2)
        canvas.paste(source, offset)

    if preview_path is not None:
        preview_path.parent.mkdir(parents=True, exist_ok=True)
        canvas.save(preview_path)

    return canvas.transpose(Image.Transpose.ROTATE_90)


async def send_image(args: argparse.Namespace) -> int:
    preview_path = Path(args.preview) if args.preview else None
    logical_image = fit_landscape_image(Path(args.image), preview_path, args.fit, args.rotate, args.background)
    bitmap = pack_big_panel(logical_image)
    target = await resolve_fresh_device(args.device, args.scan_timeout)

    begin_payload = (
        LOGICAL_WIDTH.to_bytes(2, "little")
        + LOGICAL_HEIGHT.to_bytes(2, "little")
        + len(bitmap).to_bytes(4, "little")
        + bytes([0x01, 0x00, 0x00])
    )

    async with SolumClient(target, args.response_timeout, use_cached_services=args.use_cached_services) as client:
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

    print(f"image={args.image}")
    if preview_path is not None:
        print(f"preview={preview_path}")
    print(f"bytes={len(bitmap)}")
    print(f"chunks={chunks}")
    print(f"display_state={state}")
    return 0


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("image")
    parser.add_argument("--device", required=True)
    parser.add_argument("--background", choices=("white", "black"), default="white")
    parser.add_argument("--scan-timeout", type=float, default=12.0)
    parser.add_argument("--response-timeout", type=float, default=180.0)
    parser.add_argument("--use-cached-services", action="store_true")
    parser.add_argument("--fit", choices=("contain", "cover"), default="contain")
    parser.add_argument("--rotate", type=int, choices=(0, 90, 180, 270), default=0)
    parser.add_argument("--preview", default="preview_cards/big_panel_last_sent.png")
    return asyncio.run(send_image(parser.parse_args()))


if __name__ == "__main__":
    raise SystemExit(main())
