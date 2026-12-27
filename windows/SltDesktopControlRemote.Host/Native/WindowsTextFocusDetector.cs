using System.Runtime.InteropServices;
using System.Windows.Automation;
using SltDesktopControlRemote.Core;

namespace SltDesktopControlRemote.Host.Native;

public sealed class WindowsTextFocusDetector : ITextFocusDetector
{
    private const int CURSOR_SHOWING = 0x00000001;
    private const uint GUI_CARETBLINKING = 0x00000001;
    private static readonly IntPtr IBeamCursor = LoadCursor(IntPtr.Zero, 32513); // IDC_IBEAM

    public (bool IsEditable, string Reason) DetectTextInputFocus()
    {
        // 1. Fast Win32 caret check (Notepad, WinForms, Win32 controls, terminals)
        try
        {
            var fg = GetForegroundWindow();
            if (fg != IntPtr.Zero)
            {
                var threadId = GetWindowThreadProcessId(fg, out _);
                var info = new GUITHREADINFO { cbSize = Marshal.SizeOf<GUITHREADINFO>() };
                if (GetGUIThreadInfo(threadId, ref info))
                {
                    if (info.hwndCaret != IntPtr.Zero &&
                        ((info.flags & GUI_CARETBLINKING) != 0 || info.rcCaret.Bottom > info.rcCaret.Top))
                    {
                        return (true, "win32_caret");
                    }
                }
            }
        }
        catch
        {
            // Continue to UIA
        }

        // 2. Windows UI Automation check (Edge/Chrome/Firefox inputs, WPF, UWP, Electron, Office)
        try
        {
            var focused = AutomationElement.FocusedElement;
            if (focused is not null)
            {
                var controlType = focused.Current.ControlType;
                var isEnabled = focused.Current.IsEnabled;

                if (isEnabled && controlType == ControlType.Edit)
                {
                    if (focused.TryGetCurrentPattern(ValuePattern.Pattern, out var vpObj) && vpObj is ValuePattern vp)
                    {
                        if (!vp.Current.IsReadOnly)
                            return (true, "uia_edit");
                    }
                    else
                    {
                        return (true, "uia_edit_control");
                    }
                }

                if (isEnabled && controlType == ControlType.Document)
                {
                    if (focused.TryGetCurrentPattern(ValuePattern.Pattern, out var vpObj) && vpObj is ValuePattern vp)
                    {
                        if (!vp.Current.IsReadOnly)
                            return (true, "uia_document_editable");
                    }
                    else if (focused.TryGetCurrentPattern(TextPattern.Pattern, out _) &&
                             focused.Current.IsKeyboardFocusable)
                    {
                        // Avoid triggering on read-only web pages unless cursor is also I-Beam or class suggests editor
                        var cls = focused.Current.ClassName ?? string.Empty;
                        if (cls.Contains("Edit", StringComparison.OrdinalIgnoreCase) ||
                            cls.Contains("RichEdit", StringComparison.OrdinalIgnoreCase) ||
                            cls.Contains("Scintilla", StringComparison.OrdinalIgnoreCase))
                        {
                            return (true, "uia_text_editor");
                        }
                    }
                }

                if (isEnabled && controlType == ControlType.ComboBox &&
                    focused.TryGetCurrentPattern(ValuePattern.Pattern, out var comboVpObj) &&
                    comboVpObj is ValuePattern comboVp &&
                    !comboVp.Current.IsReadOnly)
                {
                    return (true, "uia_combobox_editable");
                }
            }
        }
        catch
        {
            // UIA can throw ElementNotAvailableException during rapid window transitions
        }

        // 3. Fallback: live I-Beam cursor when pointer is over an active text field
        try
        {
            var ci = new CURSORINFO { cbSize = Marshal.SizeOf<CURSORINFO>() };
            if (GetCursorInfo(ref ci) && (ci.flags & CURSOR_SHOWING) != 0 && IBeamCursor != IntPtr.Zero && ci.hCursor == IBeamCursor)
            {
                return (true, "cursor_ibeam");
            }
        }
        catch
        {
            // ignore
        }

        return (false, "none");
    }

    [StructLayout(LayoutKind.Sequential)]
    private struct RECT { public int Left, Top, Right, Bottom; }

    [StructLayout(LayoutKind.Sequential)]
    private struct POINT { public int X, Y; }

    [StructLayout(LayoutKind.Sequential)]
    private struct GUITHREADINFO
    {
        public int cbSize;
        public uint flags;
        public IntPtr hwndActive;
        public IntPtr hwndFocus;
        public IntPtr hwndCapture;
        public IntPtr hwndMenuOwner;
        public IntPtr hwndMoveSize;
        public IntPtr hwndCaret;
        public RECT rcCaret;
    }

    [StructLayout(LayoutKind.Sequential)]
    private struct CURSORINFO
    {
        public int cbSize;
        public int flags;
        public IntPtr hCursor;
        public POINT ptScreenPos;
    }

    [DllImport("user32.dll")]
    private static extern IntPtr GetForegroundWindow();

    [DllImport("user32.dll")]
    private static extern uint GetWindowThreadProcessId(IntPtr hWnd, out uint lpdwProcessId);

    [DllImport("user32.dll")]
    private static extern bool GetGUIThreadInfo(uint idThread, ref GUITHREADINFO lpgui);

    [DllImport("user32.dll")]
    private static extern bool GetCursorInfo(ref CURSORINFO pci);

    [DllImport("user32.dll")]
    private static extern IntPtr LoadCursor(IntPtr hInstance, int lpCursorName);
}
