param(
    [string]$Title = 'Minecraft'
)

Add-Type @"
using System;
using System.Runtime.InteropServices;
using System.Text;
using System.Collections.Generic;
public class WinClose {
    [DllImport("user32.dll")] public static extern bool EnumWindows(EnumWindowsProc cb, IntPtr lparam);
    public delegate bool EnumWindowsProc(IntPtr hWnd, IntPtr lParam);
    [DllImport("user32.dll")] public static extern bool IsWindowVisible(IntPtr hWnd);
    [DllImport("user32.dll")] public static extern int GetWindowText(IntPtr hWnd, StringBuilder s, int max);
    [DllImport("user32.dll")] public static extern int GetWindowTextLength(IntPtr hWnd);
    [DllImport("user32.dll")] public static extern uint GetWindowThreadProcessId(IntPtr hWnd, out uint pid);
    [DllImport("user32.dll")] public static extern bool PostMessage(IntPtr hWnd, uint msg, IntPtr wParam, IntPtr lParam);
    public static List<IntPtr> Find(string title) {
        var list = new List<IntPtr>();
        EnumWindows(delegate(IntPtr h, IntPtr l) {
            if (!IsWindowVisible(h)) return true;
            int len = GetWindowTextLength(h);
            if (len == 0) return true;
            var sb = new StringBuilder(len + 1);
            GetWindowText(h, sb, len + 1);
            if (!sb.ToString().Contains(title)) return true;
            uint p; GetWindowThreadProcessId(h, out p);
            string name;
            try { name = System.Diagnostics.Process.GetProcessById((int)p).ProcessName; } catch { return true; }
            if (name == "java" || name == "javaw") list.Add(h);
            return true;
        }, IntPtr.Zero);
        return list;
    }
    public static int Close(string title) {
        int n = 0;
        foreach (var h in Find(title)) {
            PostMessage(h, 0x0010, IntPtr.Zero, IntPtr.Zero); // WM_CLOSE
            n++;
        }
        return n;
    }
}
"@

$n = [WinClose]::Close($Title)
Write-Output ("closed " + $n + " window(s) matching '" + $Title + "'")
