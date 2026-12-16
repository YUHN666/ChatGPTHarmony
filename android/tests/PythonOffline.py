"""Run with python android/tests/PythonOffline.py path/to/app.apk.
Python 3.14 exercises the APK's pure Python modules. Host extensions stand in for
Android shared libraries. Older hosts run the same tests with their own stdlib.
"""
import json
from pathlib import Path
import subprocess
import sys
import zipfile

CHILD = r"""
import sys, json, zipfile, os
apk = sys.argv[1]
with zipfile.ZipFile(apk) as z:
    script = z.read('assets/lightchat_runner.py')
source, stdin = json.loads(sys.stdin.buffer.read())
env = dict(_libs='', _source=source, _stdin=stdin, __name__='__main__')
original = sys.stdout, sys.stderr, sys.modules['__main__']
out = original[0].buffer
if sys.version_info[:2] == (3, 14):
    # Exercise archive loading including while the audit hook is active.
    sys.path[:] = [apk + '/assets/python'] + [
        p for p in sys.path if os.path.isdir(p) and
        (p.endswith(('DLLs','lib-dynload')) or os.path.isfile(os.path.join(p, 'python314.dll')))]
    import _android_support
else:
    import statistics, decimal, fractions, random, math, dataclasses, csv
try:
    exec(compile(script, 'lightchat_runner.py', 'exec'), env)
finally:
    sys.stdout, sys.stderr, sys.modules['__main__'] = original
out.write(env['_result'].encode())
out.flush()
"""


def run(source, stdin=""):
    result = subprocess.run(
        [sys.executable, "-I", "-S", "-c", CHILD, str(apk)],
        input=json.dumps([source, stdin]).encode(), capture_output=True, timeout=12)
    if result.returncode or not result.stdout:
        raise AssertionError((source, result.returncode, result.stderr))
    assert len(result.stdout) <= 49153
    return result.stdout.decode()


apk = Path(sys.argv[1]).resolve()
with zipfile.ZipFile(apk) as z:
    assert z.testzip() is None
    assert len(z.namelist()) == len(set(z.namelist()))
    assert all(f.compress_type == zipfile.ZIP_STORED for f in z.infolist() if f.filename.endswith(".py"))
    assert "assets/PYTHON-LICENSE.txt" in z.namelist()
    assert "assets/python/encodings/__init__.py" in z.namelist()
    for abi, cpu in (("arm64-v8a", 183), ("x86_64", 62)):
        base = f"lib/{abi}/"
        for lib in ("lightpy", "python3.14", "py_math", "py__statistics", "py__random"):
            data = z.read(base + "lib" + lib + ".so")
            assert data.startswith(b"\x7fELF\x02") and int.from_bytes(data[18:20], "little") == cpu
        assert b"Java_com_yhn_lightchat_PythonService_execute" in z.read(base + "liblightpy.so")
        assert not any(name.startswith(base + "libpy_" + ext) for name in z.namelist()
                       for ext in ("_socket", "_ctypes", "_posixsubprocess"))
cases = [
    ("print(2+3)", "", "05\n"),
    ("print(input(), input())", "中文🐍\r\n测试", "0中文🐍 测试\n"),
    ("import statistics\nvalues=[float(x) for x in input().split()]\nprint(statistics.mean(values),max(values))",
     "12 18 30 24", "021.0 30.0\n"),
    ("import math, json, csv\nprint(math.isqrt(81), json.dumps(list(csv.reader(['x,y']))))",
     "", '09 [["x", "y"]]\n'),
    ("from decimal import Decimal\nfrom fractions import Fraction\nprint(Decimal('0.1')+Decimal('0.2'),Fraction(1,3))",
     "", "00.3 1/3\n"),
    ("from dataclasses import dataclass\n@dataclass\nclass P:\n    x:int\nprint(P(2))", "", "0P(x=2)\n"),
    ("import sys\nprint('警告',file=sys.stderr)", "", "0警告\n"),
    ("x=1", "", "0"),
    ("import sys\nsys.exit(0)", "", "0"),
    ("print('a\\0b')", "", "0a\0b\n"),
]
for source, stdin, expected in cases:
    actual = run(source, stdin)
    assert actual == expected, (source, actual)
for source, error in [
    ("print(x)", "NameError"),
    ("if True print(1)", "SyntaxError"),
    ("1/0", "ZeroDivisionError"),
    ("input()", "EOFError"),
    ("open('example.txt')", "PermissionError"),
    ("import os; os.listdir('.')", "PermissionError"),
    ("import sys; sys.audit('socket.__new__')", "PermissionError"),
    ("import sys; sys.exit(2)", "SystemExit: 2"),
]:
    actual = run(source)
    assert actual.startswith("1") and error in actual, (source, actual)
assert "line 2" in run("print(1)\n1/0")
assert "输出已截断" in run("print('中文' * 20000)")
print("APK packaging and 20 runner cases passed on", sys.version.split()[0])
