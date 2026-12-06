param(
    [string]$Title = 'VoxeliteLauncher',
    [string]$Out = 'shot.png',
    [int]$PidFilter = 0
)

Add-Type -AssemblyName System.Drawing
Add-Type -ReferencedAssemblies System.Drawing, System.Drawing.Primitives @"
using System;
using System.Runtime.InteropServices;
using System.Text;
using System.Collections.Generic;
public class WinShot {
    [DllImport("user32.dll")] public static extern bool EnumWindows(EnumWindowsProc cb, IntPtr lparam);
    public delegate bool EnumWindowsProc(IntPtr hWnd, IntPtr lParam);
    [DllImport("user32.dll")] public static extern bool IsWindowVisible(IntPtr hWnd);
    [DllImport("user32.dll")] public static extern int GetWindowText(IntPtr hWnd, StringBuilder s, int max);
    [DllImport("user32.dll")] public static extern int GetWindowTextLength(IntPtr hWnd);
    [DllImport("user32.dll")] public static extern bool PrintWindow(IntPtr hWnd, IntPtr hdc, uint flags);
    [DllImport("user32.dll")] public static extern uint GetWindowThreadProcessId(IntPtr hWnd, out uint pid);
    [DllImport("user32.dll")] public static extern bool GetWindowRect(IntPtr hWnd, out RECT r);
    [StructLayout(LayoutKind.Sequential)] public struct RECT { public int Left, Top, Right, Bottom; }
    public static List<IntPtr> Find(string title, uint pid) {
        var list = new List<IntPtr>();
        EnumWindows(delegate(IntPtr h, IntPtr l) {
            if (!IsWindowVisible(h)) return true;
            uint p; GetWindowThreadProcessId(h, out p);
            if (pid != 0 && p != pid) return true;
            int len = GetWindowTextLength(h);
            if (len == 0) return true;
            var sb = new StringBuilder(len + 1);
            GetWindowText(h, sb, len + 1);
            if (title.Length == 0 || sb.ToString().Contains(title)) list.Add(h);
            return true;
        }, IntPtr.Zero);
        return list;
    }
    public static void Shot(IntPtr h, string outPath) {
        RECT r; GetWindowRect(h, out r);
        int w = r.Right - r.Left, hh = r.Bottom - r.Top;
        if (w <= 0 || hh <= 0) return;
        var bmp = new System.Drawing.Bitmap(w, hh);
        var g = System.Drawing.Graphics.FromImage(bmp);
        IntPtr hdc = g.GetHdc();
        PrintWindow(h, hdc, 2); // PW_RENDERFULLCONTENT
        g.ReleaseHdc(hdc);
        g.Dispose();
        bmp.Save(outPath, System.Drawing.Imaging.ImageFormat.Png);
        bmp.Dispose();
    }
}
"@

$procs = Get-Process | Where-Object { $_.ProcessName -match 'java|voxelite|app' }
foreach ($p in $procs) {
    $windows = [WinShot]::Find($Title, [uint32]$p.Id)
    foreach ($h in $windows) {
        $file = $Out
        if ($windows.Count -gt 1) { $file = ($Out -replace '\.png$', '') + "_" + $h + ".png" }
        [WinShot]::Shot($h, $file)
        Write-Output ("saved " + $file + " pid=" + $p.Id)
    }
}
