"""Trusted bootstrap loaded by the isolated service. Inputs are Unicode objects."""
import sys
import io
import _frozen_importlib_external as _ext


# Android only extracts libraries named lib*.so. Map import names back to the
# extension modules bundled by prepare_python.py, never to a user-supplied path.
class _Extensions:
    @staticmethod
    def find_spec(fullname, path=None, target=None):
        file = _modules.get(fullname)
        if file:
            loader = _ext.ExtensionFileLoader(fullname, file)
            return _ext.spec_from_file_location(fullname, file, loader=loader)
        return None


if _libs:
    _modules = {name: _libs + "/libpy_" + name + ".so" for name in _extensions
                if name not in sys.builtin_module_names}
    sys.meta_path.insert(0, _Extensions())

import linecache
import traceback
import types

_LIMIT = 49152
_notice = "\n… 输出已截断（上限 48 KiB）".encode()


class _Output(io.TextIOBase):
    encoding = "utf-8"

    def __init__(self):
        self.data = bytearray()
        self.full = False

    def writable(self):
        return True

    def write(self, text):
        if not isinstance(text, str):
            raise TypeError("expected str")
        if not self.full:
            room = _LIMIT - len(self.data)
            piece = text[:room + 1].encode("utf-8", "backslashreplace")
            self.data.extend(piece[:room])
            self.full = len(piece) > room
        return len(text)

    def value(self):
        if self.full:
            return self.data[:_LIMIT-len(_notice)].decode("utf-8", "ignore") + _notice.decode()
        return self.data.decode("utf-8")


def _guard(event, args):
    # Defense in depth for common operations. The isolated UID, not an
    # interpreter hook, is the security boundary.
    if event == "open":
        name, mode, flags = args
        if name == _archive and mode in ("r", "rb") and not (flags & 3):
            return
        raise PermissionError("运行器不支持文件读写，请使用标准输入和 print()")
    if event.startswith(("socket.", "ctypes.", "subprocess.", "os.", "shutil.", "pty.")):
        raise PermissionError("运行器不支持网络、文件管理或系统命令")
    if event == "import" and _libs and args[1] and args[1] not in _modules.values():
        raise PermissionError("不允许加载外部模块")


def _run():
    sink = _Output()
    sys.stdin = sys.__stdin__ = io.StringIO(_stdin, newline=None)
    sys.stdout = sys.__stdout__ = sys.stderr = sys.__stderr__ = sink
    sys.argv = ["main.py"]
    user = types.ModuleType("__main__")
    user.__file__ = "main.py"
    sys.modules["__main__"] = user
    linecache.cache["main.py"] = (len(_source), None, _source.splitlines(True), "main.py")
    sys.addaudithook(_guard)
    error = False
    try:
        exec(compile(_source, "main.py", "exec", dont_inherit=True), user.__dict__)
    except SystemExit as exc:
        if exc.code is not None and exc.code != 0:
            error = True
            print("SystemExit:", exc.code)
    except BaseException as exc:
        error = True
        try:
            traceback.print_exception(type(exc), exc, exc.__traceback__.tb_next, limit=-12, file=sink)
        except BaseException:
            sink.write(type(exc).__name__ + ": " + str(exc))
    return ("1" if error else "0") + sink.value()


_archive = sys.path[0].removesuffix("/assets/python")
_result = _run()
