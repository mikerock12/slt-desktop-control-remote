using System.Drawing;
using System.Drawing.Drawing2D;
using System.Drawing.Imaging;
using System.IO;
using System.Runtime.InteropServices;
using SltDesktopControlRemote.Core;

namespace SltDesktopControlRemote.Host.Native;

public sealed class WindowsScreenCapturer : IScreenCapturer
{
    private const int CURSOR_SHOWING = 0x00000001;
    private const int DI_NORMAL = 0x0003;
    private const uint SRCCOPY = 0x00CC0020;
    private const uint CAPTUREBLT = 0x40000000;
    private const int MONITORINFOF_PRIMARY = 0x00000001;

    private static readonly ImageCodecInfo? JpegEncoder =
        ImageCodecInfo.GetImageEncoders().FirstOrDefault(c => c.FormatID == ImageFormat.Jpeg.Guid);

    private readonly object _captureLock = new();

    public List<MonitorDescriptor> GetMonitors()
    {
        var list = new List<MonitorDescriptor>();
        var idx = 0;

        bool Callback(IntPtr hMonitor, IntPtr hdcMonitor, ref RECT lprcMonitor, IntPtr dwData)
        {
            var info = new MONITORINFO { cbSize = Marshal.SizeOf<MONITORINFO>() };
            if (GetMonitorInfo(hMonitor, ref info))
            {
                var r = info.rcMonitor;
                var isPrimary = (info.dwFlags & MONITORINFOF_PRIMARY) != 0;
                list.Add(new MonitorDescriptor(
                    Id: idx,
                    Name: isPrimary ? $"Monitor {idx + 1} (Principal)" : $"Monitor {idx + 1}",
                    X: r.Left,
                    Y: r.Top,
                    Width: Math.Max(1, r.Right - r.Left),
                    Height: Math.Max(1, r.Bottom - r.Top),
                    Primary: isPrimary
                ));
                idx++;
            }
            return true;
        }

        EnumDisplayMonitors(IntPtr.Zero, IntPtr.Zero, Callback, IntPtr.Zero);

        if (list.Count == 0)
        {
            list.Add(new MonitorDescriptor(0, "Monitor 1 (Principal)", 0, 0, 1920, 1080, true));
        }

        return list;
    }

    public CapturedFrame? Capture(int monitorId, int jpegQuality, double scale)
    {
        lock (_captureLock)
        {
            var monitors = GetMonitors();
            var monitor = monitors.FirstOrDefault(m => m.Id == monitorId)
                          ?? monitors.FirstOrDefault(m => m.Primary)
                          ?? monitors[0];

            var width = monitor.Width;
            var height = monitor.Height;
            if (width <= 0 || height <= 0) return null;

            using var rawBitmap = new Bitmap(width, height, PixelFormat.Format24bppRgb);
            using (var g = Graphics.FromImage(rawBitmap))
            {
                var destHdc = g.GetHdc();
                var srcHdc = GetDC(IntPtr.Zero);
                try
                {
                    BitBlt(destHdc, 0, 0, width, height, srcHdc, monitor.X, monitor.Y, SRCCOPY | CAPTUREBLT);
                }
                finally
                {
                    ReleaseDC(IntPtr.Zero, srcHdc);
                    g.ReleaseHdc(destHdc);
                }

                // Draw live Windows cursor onto frame for accurate visual feedback
                var (cursorX, cursorY, cursorVisible) = DrawCursor(g, monitor);

                var clampedScale = Math.Clamp(scale, 0.35, 1.0);
                var outW = Math.Max(320, (int)Math.Round(width * clampedScale));
                var outH = Math.Max(180, (int)Math.Round(height * clampedScale));

                Bitmap encodeTarget = rawBitmap;
                Bitmap? scaledBitmap = null;
                try
                {
                    if (outW != width || outH != height)
                    {
                        scaledBitmap = new Bitmap(outW, outH, PixelFormat.Format24bppRgb);
                        using var sg = Graphics.FromImage(scaledBitmap);
                        sg.InterpolationMode = InterpolationMode.Bilinear;
                        sg.CompositingQuality = CompositingQuality.HighSpeed;
                        sg.DrawImage(rawBitmap, 0, 0, outW, outH);
                        encodeTarget = scaledBitmap;
                    }

                    var jpegBytes = EncodeJpeg(encodeTarget, Math.Clamp(jpegQuality, 30, 95));
                    return new CapturedFrame(
                        ScreenWidth: width,
                        ScreenHeight: height,
                        ImageWidth: encodeTarget.Width,
                        ImageHeight: encodeTarget.Height,
                        CursorX: cursorX,
                        CursorY: cursorY,
                        CursorVisible: cursorVisible,
                        MonitorId: monitor.Id,
                        JpegBytes: jpegBytes
                    );
                }
                finally
                {
                    scaledBitmap?.Dispose();
                }
            }
        }
    }

    private static (int X, int Y, bool Visible) DrawCursor(Graphics g, MonitorDescriptor monitor)
    {
        var ci = new CURSORINFO { cbSize = Marshal.SizeOf<CURSORINFO>() };
        if (!GetCursorInfo(ref ci) || (ci.flags & CURSOR_SHOWING) == 0 || ci.hCursor == IntPtr.Zero)
            return (0, 0, false);

        var relX = ci.ptScreenPos.X - monitor.X;
        var relY = ci.ptScreenPos.Y - monitor.Y;
        var inside = relX >= 0 && relX < monitor.Width && relY >= 0 && relY < monitor.Height;

        if (inside)
        {
            var hIcon = CopyIcon(ci.hCursor);
            if (hIcon != IntPtr.Zero)
            {
                try
                {
                    var drawX = relX;
                    var drawY = relY;
                    if (GetIconInfo(hIcon, out var iconInfo))
                    {
                        drawX -= iconInfo.xHotspot;
                        drawY -= iconInfo.yHotspot;
                        if (iconInfo.hbmMask != IntPtr.Zero) DeleteObject(iconInfo.hbmMask);
                        if (iconInfo.hbmColor != IntPtr.Zero) DeleteObject(iconInfo.hbmColor);
                    }

                    var hdc = g.GetHdc();
                    try
                    {
                        DrawIconEx(hdc, drawX, drawY, hIcon, 0, 0, 0, IntPtr.Zero, DI_NORMAL);
                    }
                    finally
                    {
                        g.ReleaseHdc(hdc);
                    }
                }
                finally
                {
                    DestroyIcon(hIcon);
                }
            }
        }

        return (Math.Clamp(relX, 0, monitor.Width), Math.Clamp(relY, 0, monitor.Height), inside);
    }

    private static byte[] EncodeJpeg(Bitmap bitmap, int quality)
    {
        using var ms = new MemoryStream(65536);
        if (JpegEncoder is not null)
        {
            using var encParams = new EncoderParameters(1);
            encParams.Param[0] = new EncoderParameter(Encoder.Quality, (long)quality);
            bitmap.Save(ms, JpegEncoder, encParams);
        }
        else
        {
            bitmap.Save(ms, ImageFormat.Jpeg);
        }
        return ms.ToArray();
    }

    private delegate bool MonitorEnumProc(IntPtr hMonitor, IntPtr hdcMonitor, ref RECT lprcMonitor, IntPtr dwData);

    [StructLayout(LayoutKind.Sequential)]
    private struct RECT { public int Left, Top, Right, Bottom; }

    [StructLayout(LayoutKind.Sequential)]
    private struct POINT { public int X, Y; }

    [StructLayout(LayoutKind.Sequential)]
    private struct MONITORINFO
    {
        public int cbSize;
        public RECT rcMonitor;
        public RECT rcWork;
        public int dwFlags;
    }

    [StructLayout(LayoutKind.Sequential)]
    private struct CURSORINFO
    {
        public int cbSize;
        public int flags;
        public IntPtr hCursor;
        public POINT ptScreenPos;
    }

    [StructLayout(LayoutKind.Sequential)]
    private struct ICONINFO
    {
        public bool fIcon;
        public int xHotspot;
        public int yHotspot;
        public IntPtr hbmMask;
        public IntPtr hbmColor;
    }

    [DllImport("user32.dll")]
    private static extern bool EnumDisplayMonitors(IntPtr hdc, IntPtr lprcClip, MonitorEnumProc lpfnEnum, IntPtr dwData);

    [DllImport("user32.dll")]
    private static extern bool GetMonitorInfo(IntPtr hMonitor, ref MONITORINFO lpmi);

    [DllImport("user32.dll")]
    private static extern IntPtr GetDC(IntPtr hWnd);

    [DllImport("user32.dll")]
    private static extern int ReleaseDC(IntPtr hWnd, IntPtr hDC);

    [DllImport("gdi32.dll")]
    private static extern bool BitBlt(IntPtr hdcDest, int xDest, int yDest, int width, int height, IntPtr hdcSrc, int xSrc, int ySrc, uint rop);

    [DllImport("user32.dll")]
    private static extern bool GetCursorInfo(ref CURSORINFO pci);

    [DllImport("user32.dll")]
    private static extern IntPtr CopyIcon(IntPtr hIcon);

    [DllImport("user32.dll")]
    private static extern bool DestroyIcon(IntPtr hIcon);

    [DllImport("user32.dll")]
    private static extern bool GetIconInfo(IntPtr hIcon, out ICONINFO piconinfo);

    [DllImport("user32.dll")]
    private static extern bool DrawIconEx(IntPtr hdc, int xLeft, int yTop, IntPtr hIcon, int cxWidth, int cyHeight, int istepIfAniCur, IntPtr hbrFlickerFreeDraw, int diFlags);

    [DllImport("gdi32.dll")]
    private static extern bool DeleteObject(IntPtr hObject);
}
