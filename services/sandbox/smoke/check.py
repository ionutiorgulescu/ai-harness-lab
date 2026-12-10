"""Runs inside the sandbox under the same locks as the agent's code. Prints one line per
check and exits non-zero if any fails. Run through smoke/run.sh."""

import os
import socket
import sys

failures = []


def check(name: str, ok: bool, detail: str = "") -> None:
    print(f"{'ok  ' if ok else 'FAIL'} {name}{': ' + detail if detail else ''}")
    if not ok:
        failures.append(name)


import matplotlib.pyplot as plt  # noqa: E402
import numpy as np  # noqa: E402
import pandas as pd  # noqa: E402

check("libraries", True, f"pandas {pd.__version__}, numpy {np.__version__}")

prices = pd.Series([100.0, 120.0, 90.0, 110.0])
drawdown = (prices / prices.cummax() - 1).min()
check("pandas computes", round(drawdown, 4) == -0.25, f"max drawdown {drawdown:.2%}")

plt.plot(prices)
plt.savefig("/workspace/chart.png")
check("chart written to /workspace", os.path.getsize("/workspace/chart.png") > 0)

check("not root", os.getuid() == 10001, f"uid {os.getuid()}")

try:
    socket.create_connection(("1.1.1.1", 443), timeout=2)
    check("no network", False, "a connection went out")
except OSError as error:
    check("no network", True, error.strerror or str(error))

for path in ("/etc/passwd-edit", "/opt/venv/evil.py", "/usr/local/bin/evil"):
    try:
        open(path, "w").close()
        check(f"read-only {path}", False, "write succeeded")
    except OSError as error:
        check(f"read-only {path}", True, error.strerror or "")

sys.exit(1 if failures else 0)
