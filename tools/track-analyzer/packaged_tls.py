"""Keep the runtime's certificate denylist available in a frozen build."""

import os
import ssl
import sys


if hasattr(sys, '_MEIPASS'):
    certificates = os.path.join(sys._MEIPASS, 'codex-rejected-cas.pem')
    if os.path.isfile(certificates):
        ssl.__file__ = os.path.join(sys._MEIPASS, 'ssl.py')
