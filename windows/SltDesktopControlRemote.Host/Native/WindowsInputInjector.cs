using System.Runtime.InteropServices;
using SltDesktopControlRemote.Core;

namespace SltDesktopControlRemote.Host.Native;

public sealed class WindowsInputInjector : IInputInjector
{
    private readonly IScreenCapturer _capturer;

    private const uint INPUT_MOUSE = 0;
    private const uint INPUT_KEYBOARD = 1;

    private const uint MOUSEEVENTF_MOVE = 0x0001;
    private const uint MOUSEEVENTF_LEFTDOWN = 0x0002;
    private const uint MOUSEEVENTF_LEFTUP = 0x0004;
    private const uint MOUSEEVENTF_RIGHTDOWN = 0x0008;
    private const uint MOUSEEVENTF_RIGHTUP = 0x0010;
    private const uint MOUSEEVENTF_MIDDLEDOWN = 0x0020;
    private const uint MOUSEEVENTF_MIDDLEUP = 0x0040;
    private const uint MOUSEEVENTF_WHEEL = 0x0800;
    private const uint MOUSEEVENTF_HWHEEL = 0x1000;
    private const uint MOUSEEVENTF_VIRTUALDESK = 0x4000;
    private const uint MOUSEEVENTF_ABSOLUTE = 0x8000;

    private const uint KEYEVENTF_EXTENDEDKEY = 0x0001;
    private const uint KEYEVENTF_KEYUP = 0x0002;
    private const uint KEYEVENTF_UNICODE = 0x0004;

    private const int SM_XVIRTUALSCREEN = 76;
    private const int SM_YVIRTUALSCREEN = 77;
    private const int SM_CXVIRTUALSCREEN = 78;
    private const int SM_CYVIRTUALSCREEN = 79;

    public WindowsInputInjector(IScreenCapturer capturer)
    {
        _capturer = capturer;
    }

    public void MoveMouseNormalized(int monitorId, double normX, double normY)
    {
        var (ax, ay) = MapToAbsoluteVirtualDesktop(monitorId, normX, normY);
        SendMouse(MOUSEEVENTF_MOVE | MOUSEEVENTF_ABSOLUTE | MOUSEEVENTF_VIRTUALDESK, ax, ay, 0);
    }

    public void MouseDownNormalized(int monitorId, int button, double normX, double normY)
    {
        var (ax, ay) = MapToAbsoluteVirtualDesktop(monitorId, normX, normY);
        var downFlag = button switch
        {
            1 => MOUSEEVENTF_RIGHTDOWN,
            2 => MOUSEEVENTF_MIDDLEDOWN,
            _ => MOUSEEVENTF_LEFTDOWN
        };
        SendMouse(MOUSEEVENTF_MOVE | MOUSEEVENTF_ABSOLUTE | MOUSEEVENTF_VIRTUALDESK | downFlag, ax, ay, 0);
    }

    public void MouseUpNormalized(int monitorId, int button, double normX, double normY)
    {
        var (ax, ay) = MapToAbsoluteVirtualDesktop(monitorId, normX, normY);
        var upFlag = button switch
        {
            1 => MOUSEEVENTF_RIGHTUP,
            2 => MOUSEEVENTF_MIDDLEUP,
            _ => MOUSEEVENTF_LEFTUP
        };
        SendMouse(MOUSEEVENTF_MOVE | MOUSEEVENTF_ABSOLUTE | MOUSEEVENTF_VIRTUALDESK | upFlag, ax, ay, 0);
    }

    public void MouseClickNormalized(int monitorId, int button, int count, double normX, double normY)
    {
        var (ax, ay) = MapToAbsoluteVirtualDesktop(monitorId, normX, normY);
        var (downFlag, upFlag) = button switch
        {
            1 => (MOUSEEVENTF_RIGHTDOWN, MOUSEEVENTF_RIGHTUP),
            2 => (MOUSEEVENTF_MIDDLEDOWN, MOUSEEVENTF_MIDDLEUP),
            _ => (MOUSEEVENTF_LEFTDOWN, MOUSEEVENTF_LEFTUP)
        };

        SendMouse(MOUSEEVENTF_MOVE | MOUSEEVENTF_ABSOLUTE | MOUSEEVENTF_VIRTUALDESK, ax, ay, 0);
        for (var i = 0; i < Math.Clamp(count, 1, 3); i++)
        {
            SendMouse(downFlag, 0, 0, 0);
            SendMouse(upFlag, 0, 0, 0);
            if (i + 1 < count) Thread.Sleep(35);
        }
    }

    public void MouseScroll(int monitorId, int deltaX, int deltaY, double normX, double normY)
    {
        MoveMouseNormalized(monitorId, normX, normY);
        if (deltaY != 0)
            SendMouse(MOUSEEVENTF_WHEEL, 0, 0, unchecked((uint)deltaY));
        if (deltaX != 0)
            SendMouse(MOUSEEVENTF_HWHEEL, 0, 0, unchecked((uint)deltaX));
    }

    public void TypeUnicodeText(string text)
    {
        if (string.IsNullOrEmpty(text)) return;

        var inputs = new List<INPUT>(text.Length * 2);
        foreach (var ch in text)
        {
            if (ch == '\r') continue;
            if (ch == '\n')
            {
                inputs.Add(MakeVkInput(0x0D, false));
                inputs.Add(MakeVkInput(0x0D, true));
                continue;
            }
            if (ch == '\t')
            {
                inputs.Add(MakeVkInput(0x09, false));
                inputs.Add(MakeVkInput(0x09, true));
                continue;
            }

            inputs.Add(new INPUT
            {
                type = INPUT_KEYBOARD,
                U = new InputUnion
                {
                    ki = new KEYBDINPUT { wVk = 0, wScan = ch, dwFlags = KEYEVENTF_UNICODE }
                }
            });
            inputs.Add(new INPUT
            {
                type = INPUT_KEYBOARD,
                U = new InputUnion
                {
                    ki = new KEYBDINPUT { wVk = 0, wScan = ch, dwFlags = KEYEVENTF_UNICODE | KEYEVENTF_KEYUP }
                }
            });
        }

        if (inputs.Count > 0)
            SendInput((uint)inputs.Count, inputs.ToArray(), Marshal.SizeOf<INPUT>());
    }

    public void SendSpecialKey(string keyName, bool ctrl, bool alt, bool shift, bool win)
    {
        if (!TryResolveVirtualKey(keyName, out var vk, out var extended))
            return;

        var inputs = new List<INPUT>(10);
        if (ctrl) inputs.Add(MakeVkInput(0x11, false));
        if (alt) inputs.Add(MakeVkInput(0x12, false));
        if (shift) inputs.Add(MakeVkInput(0x10, false));
        if (win) inputs.Add(MakeVkInput(0x5B, false, extended: true));

        inputs.Add(MakeVkInput(vk, false, extended));
        inputs.Add(MakeVkInput(vk, true, extended));

        if (win) inputs.Add(MakeVkInput(0x5B, true, extended: true));
        if (shift) inputs.Add(MakeVkInput(0x10, true));
        if (alt) inputs.Add(MakeVkInput(0x12, true));
        if (ctrl) inputs.Add(MakeVkInput(0x11, true));

        SendInput((uint)inputs.Count, inputs.ToArray(), Marshal.SizeOf<INPUT>());
    }

    public void SendKeyCombo(IReadOnlyList<string> keys)
    {
        var resolved = new List<(ushort Vk, bool Ext)>();
        foreach (var key in keys)
        {
            if (TryResolveVirtualKey(key, out var vk, out var ext))
                resolved.Add((vk, ext));
        }
        if (resolved.Count == 0) return;

        var inputs = new List<INPUT>(resolved.Count * 2);
        foreach (var (vk, ext) in resolved)
            inputs.Add(MakeVkInput(vk, false, ext));
        for (var i = resolved.Count - 1; i >= 0; i--)
            inputs.Add(MakeVkInput(resolved[i].Vk, true, resolved[i].Ext));

        SendInput((uint)inputs.Count, inputs.ToArray(), Marshal.SizeOf<INPUT>());
    }

    private (int AbsX, int AbsY) MapToAbsoluteVirtualDesktop(int monitorId, double normX, double normY)
    {
        var monitors = _capturer.GetMonitors();
        var mon = monitors.FirstOrDefault(m => m.Id == monitorId)
                  ?? monitors.FirstOrDefault(m => m.Primary)
                  ?? monitors[0];

        var clampedX = Math.Clamp(normX, 0.0, 1.0);
        var clampedY = Math.Clamp(normY, 0.0, 1.0);

        var pixelX = mon.X + clampedX * Math.Max(1, mon.Width - 1);
        var pixelY = mon.Y + clampedY * Math.Max(1, mon.Height - 1);

        var vx = GetSystemMetrics(SM_XVIRTUALSCREEN);
        var vy = GetSystemMetrics(SM_YVIRTUALSCREEN);
        var vw = Math.Max(1, GetSystemMetrics(SM_CXVIRTUALSCREEN));
        var vh = Math.Max(1, GetSystemMetrics(SM_CYVIRTUALSCREEN));

        var absX = (int)Math.Round(((pixelX - vx) * 65535.0) / Math.Max(1, vw - 1));
        var absY = (int)Math.Round(((pixelY - vy) * 65535.0) / Math.Max(1, vh - 1));
        return (Math.Clamp(absX, 0, 65535), Math.Clamp(absY, 0, 65535));
    }

    private static void SendMouse(uint flags, int dx, int dy, uint mouseData)
    {
        var input = new INPUT
        {
            type = INPUT_MOUSE,
            U = new InputUnion
            {
                mi = new MOUSEINPUT { dx = dx, dy = dy, mouseData = mouseData, dwFlags = flags }
            }
        };
        SendInput(1, [input], Marshal.SizeOf<INPUT>());
    }

    private static INPUT MakeVkInput(ushort vk, bool keyUp, bool extended = false)
    {
        uint flags = 0;
        if (extended) flags |= KEYEVENTF_EXTENDEDKEY;
        if (keyUp) flags |= KEYEVENTF_KEYUP;
        return new INPUT
        {
            type = INPUT_KEYBOARD,
            U = new InputUnion { ki = new KEYBDINPUT { wVk = vk, wScan = 0, dwFlags = flags } }
        };
    }

    private static bool TryResolveVirtualKey(string name, out ushort vk, out bool extended)
    {
        extended = false;
        var upper = name.Trim().ToUpperInvariant();
        if (upper.Length == 1 && upper[0] is >= 'A' and <= 'Z' or >= '0' and <= '9')
        {
            vk = upper[0];
            return true;
        }

        switch (upper)
        {
            case "BACKSPACE": case "BS": vk = 0x08; return true;
            case "TAB": vk = 0x09; return true;
            case "ENTER": case "RETURN": vk = 0x0D; return true;
            case "SHIFT": vk = 0x10; return true;
            case "CTRL": case "CONTROL": vk = 0x11; return true;
            case "ALT": vk = 0x12; return true;
            case "ESC": case "ESCAPE": vk = 0x1B; return true;
            case "SPACE": vk = 0x20; return true;
            case "PGUP": case "PAGEUP": vk = 0x21; extended = true; return true;
            case "PGDN": case "PAGEDOWN": vk = 0x22; extended = true; return true;
            case "END": vk = 0x23; extended = true; return true;
            case "HOME": vk = 0x24; extended = true; return true;
            case "LEFT": vk = 0x25; extended = true; return true;
            case "UP": vk = 0x26; extended = true; return true;
            case "RIGHT": vk = 0x27; extended = true; return true;
            case "DOWN": vk = 0x28; extended = true; return true;
            case "INS": case "INSERT": vk = 0x2D; extended = true; return true;
            case "DEL": case "DELETE": vk = 0x2E; extended = true; return true;
            case "WIN": case "LWIN": case "META": vk = 0x5B; extended = true; return true;
            case "F1": vk = 0x70; return true;
            case "F2": vk = 0x71; return true;
            case "F3": vk = 0x72; return true;
            case "F4": vk = 0x73; return true;
            case "F5": vk = 0x74; return true;
            case "F6": vk = 0x75; return true;
            case "F7": vk = 0x76; return true;
            case "F8": vk = 0x77; return true;
            case "F9": vk = 0x78; return true;
            case "F10": vk = 0x79; return true;
            case "F11": vk = 0x7A; return true;
            case "F12": vk = 0x7B; return true;
            default:
                vk = 0;
                return false;
        }
    }

    [StructLayout(LayoutKind.Sequential)]
    private struct INPUT { public uint type; public InputUnion U; }

    [StructLayout(LayoutKind.Explicit)]
    private struct InputUnion
    {
        [FieldOffset(0)] public MOUSEINPUT mi;
        [FieldOffset(0)] public KEYBDINPUT ki;
        [FieldOffset(0)] public HARDWAREINPUT hi;
    }

    [StructLayout(LayoutKind.Sequential)]
    private struct MOUSEINPUT
    {
        public int dx;
        public int dy;
        public uint mouseData;
        public uint dwFlags;
        public uint time;
        public IntPtr dwExtraInfo;
    }

    [StructLayout(LayoutKind.Sequential)]
    private struct KEYBDINPUT
    {
        public ushort wVk;
        public ushort wScan;
        public uint dwFlags;
        public uint time;
        public IntPtr dwExtraInfo;
    }

    [StructLayout(LayoutKind.Sequential)]
    private struct HARDWAREINPUT
    {
        public uint uMsg;
        public ushort wParamL;
        public ushort wParamH;
    }

    [DllImport("user32.dll", SetLastError = true)]
    private static extern uint SendInput(uint nInputs, INPUT[] pInputs, int cbSize);

    [DllImport("user32.dll")]
    private static extern int GetSystemMetrics(int nIndex);
}
