from __future__ import annotations

import argparse
import asyncio
from datetime import datetime

from bleak import BleakScanner


def format_manufacturer(data: dict[int, bytearray]) -> str:
    if not data:
        return "-"
    return " ".join(f"{key:04x}:{bytes(value).hex()}" for key, value in data.items())


async def main() -> int:
    parser = argparse.ArgumentParser(description="Scan BLE advertisements and print raw names/service/manufacturer data.")
    parser.add_argument("--timeout", type=float, default=30.0)
    parser.add_argument("--contains", default="", help="Optional case-insensitive filter for name, address, service or mfg hex.")
    args = parser.parse_args()

    print(f"SCAN_START {datetime.now().isoformat(timespec='seconds')} timeout={args.timeout:g}s")
    devices = await BleakScanner.discover(timeout=args.timeout, return_adv=True)
    needle = args.contains.lower().strip()
    shown = 0
    for address, (device, adv) in sorted(devices.items()):
        name = (device.name or adv.local_name or "").strip()
        services = ",".join(str(uuid) for uuid in (adv.service_uuids or []))
        manufacturer = format_manufacturer(adv.manufacturer_data)
        haystack = f"{address} {name} {services} {manufacturer}".lower()
        if needle and needle not in haystack:
            continue
        shown += 1
        print(
            f"{address} RSSI={adv.rssi} NAME={name!r} "
            f"MFG={manufacturer} SVCS={services or '-'}"
        )
    print(f"SCAN_DONE seen={len(devices)} shown={shown}")
    return 0


if __name__ == "__main__":
    raise SystemExit(asyncio.run(main()))
