"""Run neuauth-fixture.py against a stand-in ssh: relay reachable and relay down.

state:svc.network=up,down
"""

import os
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest

SCRIPT = Path(__file__).with_name("neuauth-fixture.py")

# Reads the port from the forward argument and the marker from the remote command.
STAND_IN = """#!{python}
import re, sys
args = " ".join(sys.argv[1:])
port = re.search(r":127\\.0\\.0\\.1:(\\d+)", args).group(1)
marker = re.search(r"taghistory-fixture-[0-9a-f]+", args).group(0)
if {up}:
    print(f"http://127.0.0.1:{{port}}/{{marker}}", flush=True)
    sys.stdin.read()
else:
    sys.exit(255)
"""


def run(up):
    with tempfile.TemporaryDirectory() as directory:
        ssh = Path(directory, "ssh")
        ssh.write_text(STAND_IN.format(python=sys.executable, up=up))
        ssh.chmod(0o755)
        env = {**os.environ, "PATH": directory + os.pathsep + os.environ["PATH"]}
        return subprocess.run(
            [sys.executable, str(SCRIPT), "host"], env=env, input="\n",
            capture_output=True, text=True, timeout=20,
        )


class FixtureTest(unittest.TestCase):
    def test_reachable_relay_names_the_browser_that_can_open_it(self):
        result = run(True)
        self.assertEqual(0, result.returncode, result.stderr)
        self.assertIn('"accounts" browser', result.stdout)

    def test_unreachable_relay_hands_out_no_address(self):
        result = run(False)
        self.assertNotEqual(0, result.returncode)
        self.assertEqual("", result.stdout)


if __name__ == "__main__":
    unittest.main()
