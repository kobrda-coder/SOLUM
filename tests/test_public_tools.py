import asyncio
import contextlib
import io
from pathlib import Path
import tempfile
import unittest
from unittest.mock import AsyncMock, MagicMock, patch

from PIL import Image

from scripts import device_erase, probe
from send_big_panel_debug import pack_big_panel
from send_big_panel_image import fit_landscape_image, resolve_fresh_device


class DeviceEraseTests(unittest.TestCase):
    def invoke(self, flags, responses):
        calls = []

        def command(_probe, cmd, **kwargs):
            calls.append(cmd)
            return responses.pop(0)

        with patch.object(device_erase.DAPAccess, "get_device", return_value=MagicMock()), \
             patch.object(device_erase, "robust_read_dpidr", return_value=0x6BA02477), \
             patch.object(device_erase, "send_command", side_effect=command), \
             patch.object(device_erase.time, "sleep"), \
             patch("sys.argv", ["device_erase", "--uid", "TEST", *flags]), \
             contextlib.redirect_stdout(io.StringIO()), contextlib.redirect_stderr(io.StringIO()):
            result = device_erase.main()
        return result, calls

    def test_default_only_reads_status(self):
        result, calls = self.invoke([], [[8, 0x27]])
        self.assertEqual(result, 0)
        self.assertEqual(calls, [device_erase.CMD_READ_LOCK_STATUS])

    def test_disabled_erase_does_not_send_erase(self):
        result, calls = self.invoke(["--erase"], [[8, 1]])
        self.assertEqual(result, 4)
        self.assertEqual(calls, [device_erase.CMD_READ_LOCK_STATUS])

    def test_missing_erase_response_fails(self):
        result, _ = self.invoke(["--erase"], [[8, 0x27], []])
        self.assertEqual(result, 5)

    def test_standard_success_response(self):
        result, calls = self.invoke(["--erase"], [[8, 0x27], [4]])
        self.assertEqual(result, 0)
        self.assertEqual(calls[-1], device_erase.CMD_ERASE_DEVICE)


class SenderTests(unittest.TestCase):
    def test_transparency_and_padding_use_selected_background(self):
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / "transparent.png"
            Image.new("RGBA", (80, 20), (0, 0, 0, 0)).save(path)
            for name, rgb in (("white", (255, 255, 255)), ("black", (0, 0, 0))):
                fitted = fit_landscape_image(path, None, "contain", 0, name)
                self.assertEqual(fitted.size, (480, 800))
                self.assertEqual(fitted.getpixel((0, 0)), rgb)
                self.assertEqual(fitted.getpixel((240, 400)), rgb)

    def test_full_frame_size_and_white_encoding(self):
        packed = pack_big_panel(Image.new("RGB", (480, 800), "white"))
        self.assertEqual(len(packed), 96000)
        self.assertEqual(set(packed), {0x55})

    def test_live_scan_returns_found_device_and_fails_if_missing(self):
        async def check():
            device = MagicMock()
            device.name = "SOLUM-B1234"
            device.address = "AA:BB:CC:DD:EE:FF"
            with patch("send_big_panel_image.BleakScanner.find_device_by_filter", new_callable=AsyncMock) as scan:
                scan.return_value = device
                self.assertIs(await resolve_fresh_device(device.address, 15), device)
                matcher = scan.call_args.args[0]
                self.assertTrue(matcher(device, MagicMock()))
                scan.return_value = None
                with self.assertRaises(TimeoutError):
                    await resolve_fresh_device(device.address, 15)
        asyncio.run(check())


class ProbeTests(unittest.TestCase):
    def test_bin_flash_sets_base_address_and_resets_without_auto_unlock(self):
        with tempfile.TemporaryDirectory() as directory:
            firmware = Path(directory) / "test.bin"
            firmware.write_bytes(b"test")
            with patch("sys.argv", ["probe", "--uid", "TEST", "flash", "--firmware", str(firmware)]), \
                 patch.object(probe, "run") as run:
                probe.main()
            load = run.call_args_list[0].args[0]
            self.assertEqual(load[0], "load")
            self.assertIn("auto_unlock=false", load)
            self.assertEqual(load[load.index("-a") + 1], "0x0")
            self.assertEqual(run.call_args_list[1].args[0][0], "reset")


if __name__ == "__main__":
    unittest.main()
