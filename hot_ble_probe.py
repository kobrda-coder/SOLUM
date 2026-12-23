import argparse
import asyncio
from bleak import BleakClient, BleakScanner

SERVICE_UUID = "b2d14f6c-6d6a-4f1a-9b6f-0d2f2f3b4001"
COMMAND_RX_UUID = "b2d14f6c-6d6a-4f1a-9b6f-0d2f2f3b4002"
RESPONSE_TX_UUID = "b2d14f6c-6d6a-4f1a-9b6f-0d2f2f3b4003"
DISPLAY_STATE_UUID = "b2d14f6c-6d6a-4f1a-9b6f-0d2f2f3b4004"


async def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--address", required=True)
    parser.add_argument("--scan-timeout", type=float, default=15.0)
    parser.add_argument("--connect-timeout", type=float, default=15.0)
    args = parser.parse_args()

    found = None

    def callback(device, adv):
        nonlocal found
        if device.address.lower() == args.address.lower():
            found = device

    scanner = BleakScanner(detection_callback=callback)
    await scanner.start()
    try:
        deadline = asyncio.get_running_loop().time() + args.scan_timeout
        while found is None and asyncio.get_running_loop().time() < deadline:
            await asyncio.sleep(0.1)
    finally:
        await scanner.stop()

    if found is None:
        print("NOT_FOUND")
        return 1

    print(f"FOUND {found.address} name={found.name!r}")

    client = BleakClient(found, timeout=args.connect_timeout, winrt={"use_cached_services": False})
    try:
        await client.connect()
        print(f"CONNECTED {client.is_connected}")
        for service in client.services:
            print(f"SERVICE {service.uuid}")
            for char in service.characteristics:
                props = ",".join(char.properties)
                print(f"CHAR {char.uuid} [{props}]")

        for uuid in (
            "00002a00-0000-1000-8000-00805f9b34fb",
            "00002a26-0000-1000-8000-00805f9b34fb",
            "00002a24-0000-1000-8000-00805f9b34fb",
        ):
            try:
                raw = await client.read_gatt_char(uuid)
                try:
                    text = bytes(raw).decode("utf-8", errors="replace")
                except Exception:
                    text = ""
                print(f"READ {uuid} hex={bytes(raw).hex()} text={text!r}")
            except Exception as exc:
                print(f"READ_ERR {uuid} {exc}")

        for uuid in (COMMAND_RX_UUID, RESPONSE_TX_UUID, DISPLAY_STATE_UUID):
            try:
                char = client.services.get_characteristic(uuid)
                print(f"HAS {uuid} -> {bool(char)}")
            except Exception as exc:
                print(f"HAS_ERR {uuid} {exc}")
        return 0
    finally:
        if client.is_connected:
            await client.disconnect()


if __name__ == "__main__":
    raise SystemExit(asyncio.run(main()))
