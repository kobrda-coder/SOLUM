from __future__ import annotations

import sys
import time
import argparse

from pyocd.probe.pydapaccess import DAPAccess

FREQ = 5000

DP_0x0 = DAPAccess.REG.DP_0x0
DP_0x4 = DAPAccess.REG.DP_0x4
DP_0x8 = DAPAccess.REG.DP_0x8
AP_0x0 = DAPAccess.REG.AP_0x0
AP_0x4 = DAPAccess.REG.AP_0x4
AP_0xC = DAPAccess.REG.AP_0xC

DCI_WDATA = 0x1000
DCI_RDATA = 0x1004
DCI_STATUS = 0x1008
RDATAVALID = 1 << 8

CMD_READ_LOCK_STATUS = 0x43110000
CMD_ERASE_DEVICE = 0x430F0000

LOCK_BITS = {
    0: "Debug Lock",
    1: "Device Erase",
    2: "Secure Debug",
    3: "Non-secure Invasive",
    4: "Non-secure Non-invasive",
    5: "Secure Invasive",
    6: "Secure Non-invasive",
}


def select_swd(probe) -> None:
    # Match pyOCD's deprecated SWJ JTAG-to-SWD sequence.
    probe.swj_sequence(51, 0xFFFFFFFFFFFFFF)
    probe.swj_sequence(16, 0xE79E)
    probe.swj_sequence(51, 0xFFFFFFFFFFFFFF)
    probe.swj_sequence(8, 0x00)
    probe.configure_swd()


def flush_call(fn, *args):
    result = fn(*args)
    fn.__self__.flush()
    return result


def write_dp(probe, reg, value: int) -> None:
    flush_call(probe.write_reg, reg, value)


def read_dp(probe, reg) -> int:
    return flush_call(probe.read_reg, reg)


def write_ap(probe, reg, value: int) -> None:
    flush_call(probe.write_reg, reg, value)


def read_ap(probe, reg) -> int:
    return flush_call(probe.read_reg, reg)


def robust_read_dpidr(probe) -> int:
    last = None
    for _ in range(5):
        try:
            select_swd(probe)
            return read_dp(probe, DP_0x0)
        except Exception as exc:
            last = exc
            time.sleep(0.15)
    raise last


def dci_set_addr(probe, addr: int) -> None:
    write_ap(probe, AP_0x4, addr)


def dci_status(probe) -> int:
    dci_set_addr(probe, DCI_STATUS)
    return read_ap(probe, AP_0xC)


def dci_rdata_read(probe) -> int:
    dci_set_addr(probe, DCI_RDATA)
    return read_ap(probe, AP_0xC)


def dci_wdata_write(probe, word: int) -> None:
    dci_set_addr(probe, DCI_WDATA)
    write_ap(probe, AP_0xC, word)


def prepare_dci(probe, ap: int, csw: int) -> None:
    write_dp(probe, DP_0x0, 0x0000001E)
    write_dp(probe, DP_0x4, 0x50000000)
    _ = read_dp(probe, DP_0x4)
    write_dp(probe, DP_0x8, (ap & 0xFF) << 24)
    write_ap(probe, AP_0x0, csw)


def drain(probe, max_words: int = 32) -> list[int]:
    words: list[int] = []
    for _ in range(max_words):
        status = dci_status(probe)
        if not (status & RDATAVALID):
            break
        words.append(dci_rdata_read(probe))
    return words


def poll_and_drain(probe, timeout_s: float, max_words: int = 32) -> list[int]:
    deadline = time.time() + timeout_s
    while time.time() < deadline:
        if dci_status(probe) & RDATAVALID:
            return drain(probe, max_words=max_words)
        time.sleep(0.03)
    return []


def send_command(probe, command_word: int, *params: int, timeout_s: float = 3.0, ap: int = 1, csw: int = 0x22000002) -> list[int]:
    prepare_dci(probe, ap=ap, csw=csw)
    _ = drain(probe)
    total_len = 4 * (2 + len(params))
    for word in [total_len, command_word, *params]:
        _ = dci_status(probe)
        dci_wdata_write(probe, word)
        time.sleep(0.03)
        _ = dci_status(probe)
    return poll_and_drain(probe, timeout_s=timeout_s)


def decode_lock_status(value: int) -> list[str]:
    return [label for bit, label in LOCK_BITS.items() if value & (1 << bit)]


def main() -> int:
    parser = argparse.ArgumentParser(description="Standard destructive Silicon Labs DCI Device Erase; no protected firmware readout.")
    parser.add_argument("--uid", required=True, help="CMSIS-DAP probe UID from pyocd list")
    parser.add_argument("--erase", action="store_true", help="Permanently erase original application and RAM")
    parser.add_argument("--retries", type=int, default=5)
    parser.add_argument("--delay", type=float, default=0.35)
    parser.add_argument("--freq", type=int, default=FREQ)
    parser.add_argument("--ap", type=int, default=1)
    parser.add_argument("--csw", type=lambda value: int(value, 0), default=0x22000002)
    args = parser.parse_args()
    if args.retries < 1:
        parser.error("--retries must be at least 1")

    probe = DAPAccess.get_device(args.uid)
    if probe is None:
        print(f"Probe {args.uid} nebyla nalezena", file=sys.stderr)
        return 2
    probe.open()
    try:
        probe.set_deferred_transfer(False)
        probe.connect(DAPAccess.PORT.SWD)
        probe.set_clock(args.freq)
        print(f"Probe UID : {probe.get_unique_id()}")
        print(f"DPIDR     : 0x{robust_read_dpidr(probe):08X}")
        print(f"DCI AP    : {args.ap}")
        print(f"DCI CSW   : 0x{args.csw:08X}")

        last_exc = None
        lock_resp = []
        for attempt in range(1, args.retries + 1):
            try:
                print(f"DCI lock-status pokus {attempt}/{args.retries}")
                lock_resp = send_command(probe, CMD_READ_LOCK_STATUS, timeout_s=2.0, ap=args.ap, csw=args.csw)
                break
            except Exception as exc:
                last_exc = exc
                print(f"DCI lock-status chyba: {exc}", file=sys.stderr)
                time.sleep(args.delay)
                try:
                    select_swd(probe)
                    _ = read_dp(probe, DP_0x0)
                except Exception:
                    pass
        if not lock_resp and last_exc:
            raise last_exc
        print(f"Lock resp : {[hex(x) for x in lock_resp]}")
        if len(lock_resp) != 2 or lock_resp[0] != 8:
            print("Nepodarilo se precist lock status.", file=sys.stderr)
            return 3

        lock_status = lock_resp[1]
        print(f"Lock bits : 0x{lock_status:08X}")
        print("Enabled   : " + ", ".join(decode_lock_status(lock_status)))
        if not args.erase:
            print("Status only. Use --erase to permanently erase the original application.")
            return 0
        if not (lock_status & 0x1):
            print("Debug is already unlocked; Device Erase is not needed.")
            return 0
        if not (lock_status & 0x2):
            print("Device Erase neni povoleny. Tudy se neodemkneme.", file=sys.stderr)
            return 4

        print("")
        print("Posilam Erase Device pres DCI...")
        erase_resp = []
        last_exc = None
        for attempt in range(1, args.retries + 1):
            try:
                print(f"DCI erase pokus {attempt}/{args.retries}")
                erase_resp = send_command(probe, CMD_ERASE_DEVICE, timeout_s=20.0, ap=args.ap, csw=args.csw)
                break
            except Exception as exc:
                last_exc = exc
                print(f"DCI erase chyba: {exc}", file=sys.stderr)
                time.sleep(args.delay)
                try:
                    select_swd(probe)
                    _ = read_dp(probe, DP_0x0)
                except Exception:
                    pass
        if not erase_resp and last_exc:
            raise last_exc
        print(f"Erase resp: {[hex(x) for x in erase_resp]}")
        if erase_resp != [0x4]:
            print("Unexpected or missing erase response. Do not assume erase succeeded.", file=sys.stderr)
            return 5
        print("Cekam 8 s na dokonceni erase/recover...")
        time.sleep(8.0)
        return 0
    finally:
        try:
            probe.disconnect()
        except Exception:
            pass
        probe.close()


if __name__ == "__main__":
    raise SystemExit(main())
