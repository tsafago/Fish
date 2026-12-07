param(
    [Parameter(Mandatory=$true)][string]$Image,
    [Parameter(Mandatory=$true)][string]$Fixture
)
$ErrorActionPreference='Stop'
$exe=(Resolve-Path -LiteralPath (Join-Path $Image 'Fish.exe')).Path
$data=(Resolve-Path -LiteralPath $Fixture).Path
$cases=Import-Csv -LiteralPath (Join-Path $data 'positions.csv')
if (-not $cases) { throw 'Missing native measurements from ShortcutPlacementSmoke.' }

Add-Type -TypeDefinition @'
using System;
using System.Collections.Generic;
using System.Runtime.InteropServices;
using System.Text;
public static class FishShortcutProbe {
    delegate bool Callback(IntPtr hwnd,IntPtr unused);
    [StructLayout(LayoutKind.Sequential)] struct Rect { public int L,T,R,B; }
    [DllImport("user32")] static extern bool EnumWindows(Callback callback,IntPtr arg);
    [DllImport("user32")] static extern uint GetWindowThreadProcessId(IntPtr hwnd,out int pid);
    [DllImport("user32")] static extern bool IsWindowVisible(IntPtr hwnd);
    [DllImport("user32")] static extern bool IsZoomed(IntPtr hwnd);
    [DllImport("user32")] static extern int GetDpiForWindow(IntPtr hwnd);
    [DllImport("user32",CharSet=CharSet.Unicode)] static extern int GetWindowText(IntPtr hwnd,StringBuilder name,int length);
    [DllImport("user32")] public static extern bool PostMessageW(IntPtr hwnd,uint message,IntPtr wp,IntPtr lp);
    [DllImport("dwmapi")] static extern int DwmGetWindowAttribute(IntPtr hwnd,int attr,out Rect rect,int size);
    public static IntPtr[] Windows(int[] pids) {
        var results=new List<IntPtr>();
        EnumWindows(delegate(IntPtr hwnd,IntPtr arg) {
            int pid;
            GetWindowThreadProcessId(hwnd,out pid);
            if (!IsWindowVisible(hwnd) || Array.IndexOf(pids,pid)<0) return true;
            var name=new StringBuilder(32);
            GetWindowText(hwnd,name,name.Capacity);
            if (name.ToString()=="Fish") results.Add(hwnd);
            return true;
        },IntPtr.Zero);
        return results.ToArray();
    }
    public static string Measure(IntPtr hwnd) {
        Rect frame;
        if (DwmGetWindowAttribute(hwnd,9,out frame,Marshal.SizeOf(typeof(Rect)))!=0) return "";
        return String.Format("{0}:{1}:{2} {3} {4} {5}",GetDpiForWindow(hwnd),
            IsZoomed(hwnd) ? "max" : "restored",frame.L,frame.T,frame.R,frame.B);
    }
}
'@

function Get-PreviewProcesses {
    Get-Process -Name Fish -ErrorAction SilentlyContinue | Where-Object {$_.Path -eq $exe}
}
function Get-PreviewWindows {
    $pids=@(Get-PreviewProcesses | ForEach-Object {$_.Id})
    if ($pids.Count) { [FishShortcutProbe]::Windows([int[]]$pids) }
}

if (@(Get-PreviewProcesses).Count) { throw "Close the preview at $exe before running this fixture." }
$savedJavaOptions=$env:JAVA_TOOL_OPTIONS
$env:JAVA_TOOL_OPTIONS="-Dfish.testMode=true -Dfish.test.kiosk=false `"-Dfish.test.startupDir=$data\test-startup`""
$seen=@()
try {
    foreach ($case in $cases) {
        $entry=Join-Path $data ($case.Index+'.lnk')
        Start-Process -FilePath $entry
        $deadline=[DateTime]::UtcNow.AddSeconds(25)
        $handle=[IntPtr]::Zero
        while ([DateTime]::UtcNow -lt $deadline) {
            $added=@(Get-PreviewWindows | Where-Object {$_ -notin $seen})
            if ($added.Count -eq 1) { $handle=$added[0]; break }
            Start-Sleep -Milliseconds 100
        }
        if ($handle -eq [IntPtr]::Zero) { throw "No new packaged window for shortcut $entry." }
        $seen+=$handle
        $mode=if ($case.Mode -eq 'MAXIMIZED') {'max'} else {'restored'}
        $expected="$($case.Dpi):${mode}:$($case.Frame)"
        $matching=0
        while ([DateTime]::UtcNow -lt $deadline) {
            $actual=[FishShortcutProbe]::Measure($handle)
            if ($actual -eq $expected) { $matching++ } else { $matching=0 }
            if ($matching -eq 4) { break }
            Start-Sleep -Milliseconds 125
        }
        if ($matching -ne 4) { throw "Shortcut $entry expected $expected, measured $actual." }
        Write-Host "$($case.Mode) $actual"
    }
} finally {
    foreach ($handle in @(Get-PreviewWindows)) {
        [void][FishShortcutProbe]::PostMessageW($handle,0x10,[IntPtr]::Zero,[IntPtr]::Zero)
    }
    $deadline=[DateTime]::UtcNow.AddSeconds(8)
    while (@(Get-PreviewProcesses).Count -and [DateTime]::UtcNow -lt $deadline) { Start-Sleep -Milliseconds 125 }
    foreach ($process in @(Get-PreviewProcesses)) { Stop-Process -Id $process.Id }
    $env:JAVA_TOOL_OPTIONS=$savedJavaOptions
}
