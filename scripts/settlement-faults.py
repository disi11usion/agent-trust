"""Run all EVID-58 local process checks or the named groups. Requires the test-only fault build."""
import argparse

from external_fixture import fixture
from settlement_concurrency import capacity, duplicates
from settlement_crashes import merchant_crashes, platform_crashes
from settlement_late import expiry, revoke_first, revoke_second
from settlement_orders import altered_orders
from settlement_rejections import altered_parameters, conclusions, receipts
from settlement_support import merchant_api


def main():
    if not __debug__:
        raise RuntimeError("Assertions must be enabled")
    groups = ("concurrency", "rejections", "merchant", "platform", "late", "capacity")
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("groups", nargs="*", metavar="GROUP", help=", ".join(groups))
    selected = parser.parse_args().groups or groups
    if not set(selected) <= set(groups):
        parser.error("Expected groups from " + ", ".join(groups))
    if "platform" in selected:
        with fixture(start_platform=False, settlement=True) as s:
            platform_crashes(s)
    if "merchant" in selected:
        with fixture(settlement=True, faults=True) as s:
            merchant_crashes(s)
    if set(selected).difference(("merchant", "platform")):
        with fixture(settlement=True) as s:
            merchant_api(s.merchant.port)
            if "concurrency" in selected:
                duplicates(s, False)
                duplicates(s, True)
            if "rejections" in selected:
                altered_orders(s)
                altered_parameters(s)
                conclusions(s)
                receipts(s)
            if "capacity" in selected:
                capacity(s)
            if "late" in selected:
                revoke_first(s)
                revoke_second(s)
                expiry(s)


if __name__ == "__main__":
    main()
