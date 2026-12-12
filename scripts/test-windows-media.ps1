param(
    [Parameter(Mandatory)][ValidateSet('Playing', 'Paused', 'Pause', 'Play', 'Next', 'Previous', 'Absent', 'Seek', 'Position', 'Progress')][string] $Operation,
    [Parameter(Mandatory)][string] $Title,
    [Parameter(Mandatory)][string] $Marker,
    [long] $PositionMs = -1
)

$ErrorActionPreference = 'Stop'
Add-Type -AssemblyName System.Runtime.WindowsRuntime
Add-Type -AssemblyName System.Drawing
$managerType = [Windows.Media.Control.GlobalSystemMediaTransportControlsSessionManager, Windows.Media.Control, ContentType=WindowsRuntime]
$propertiesType = [Windows.Media.Control.GlobalSystemMediaTransportControlsSessionMediaProperties, Windows.Media.Control, ContentType=WindowsRuntime]
$asTask = [System.WindowsRuntimeSystemExtensions].GetMethods() | Where-Object {
    $_.Name -eq 'AsTask' -and $_.IsGenericMethodDefinition -and $_.GetParameters().Count -eq 1 -and
    $_.GetParameters()[0].ParameterType.Name -eq 'IAsyncOperation`1'
} | Select-Object -First 1

function Await-WindowsOperation($Operation, [Type] $Type) {
    $task = $asTask.MakeGenericMethod($Type).Invoke($null, @($Operation))
    if (-not $task.Wait(3500)) { throw 'Windows media API did not reply' }
    $task.Result
}

$streamType = [Windows.Storage.Streams.IRandomAccessStreamWithContentType, Windows.Storage.Streams, ContentType=WindowsRuntime]
$coverDiagnostic = 'Not checked'
$expectRed = $Title.EndsWith(' A')
Add-Type -TypeDefinition @"
using System;
using System.IO;
using System.Runtime.InteropServices;
using System.Runtime.InteropServices.ComTypes;

public static class UtaloomCoverProbe {
    [DllImport("shcore.dll", ExactSpelling = true)]
    private static extern int CreateStreamOverRandomAccessStream(IntPtr stream, ref Guid iid, out IntPtr result);

    public static byte[] Read(object winRtStream) {
        var unknown = Marshal.GetIUnknownForObject(winRtStream);
        var randomId = new Guid("905a0fe1-bc53-11df-8c49-001e4fc686da");
        var streamId = new Guid("0000000c-0000-0000-c000-000000000046");
        IntPtr random = IntPtr.Zero;
        IntPtr raw = IntPtr.Zero;
        IStream stream = null;
        IntPtr length = Marshal.AllocHGlobal(4);
        try {
            Marshal.ThrowExceptionForHR(Marshal.QueryInterface(unknown, ref randomId, out random));
            Marshal.ThrowExceptionForHR(CreateStreamOverRandomAccessStream(random, ref streamId, out raw));
            stream = (IStream)Marshal.GetObjectForIUnknown(raw);
            using (var output = new MemoryStream()) {
                var buffer = new byte[4096];
                while (true) {
                    stream.Read(buffer, buffer.Length, length);
                    int count = Marshal.ReadInt32(length);
                    if (count == 0) return output.ToArray();
                    if (count < 0 || count > buffer.Length || output.Length + count > 2 * 1024 * 1024)
                        throw new IOException("Unexpected SMTC cover stream size");
                    output.Write(buffer, 0, count);
                }
            }
        } finally {
            if (stream != null && Marshal.IsComObject(stream)) Marshal.ReleaseComObject(stream);
            if (raw != IntPtr.Zero) Marshal.Release(raw);
            if (random != IntPtr.Zero) Marshal.Release(random);
            Marshal.Release(unknown);
            Marshal.FreeHGlobal(length);
        }
    }
}
"@

function Test-WindowsCover($thumbnail) {
    if (-not $thumbnail) { $script:coverDiagnostic = 'No thumbnail'; return $false }
    $winRtStream = Await-WindowsOperation ($thumbnail.OpenReadAsync()) $streamType
    # Windows PowerShell doesn't expose inherited IRandomAccessStream members on
    # this WinRT projection. Read the stream using the public native stream adapter.
    $bytes = [UtaloomCoverProbe]::Read($winRtStream)
    $stream = [IO.MemoryStream]::new($bytes, $false)
    try {
        if ($stream.Length -lt 24) { $script:coverDiagnostic = 'Empty cover'; return $false }
        $image = [System.Drawing.Bitmap]::new($stream)
        try {
            $pixel = $image.GetPixel([int]($image.Width / 2), [int]($image.Height / 2))
            $script:coverDiagnostic = "Cover center RGB $($pixel.R),$($pixel.G),$($pixel.B)"
            if ($expectRed) { return $pixel.R -gt 215 -and $pixel.G -lt 45 -and $pixel.B -lt 45 }
            return $pixel.B -gt 215 -and $pixel.R -lt 45 -and $pixel.G -lt 45
        } finally { $image.Dispose() }
    } finally { $stream.Dispose() }
}

$manager = Await-WindowsOperation ($managerType::RequestAsync()) $managerType
$deadline = [DateTime]::UtcNow.AddSeconds(14)
do {
    $match = $null
    $sessions = @($manager.GetSessions())
    $foundFixture = $false
    foreach ($session in $sessions) {
        # An unsigned portable app can have a shell-generated identity. Select by
        # this run's unique title instead, and never issue a command to other apps.
        try { $props = Await-WindowsOperation ($session.TryGetMediaPropertiesAsync()) $propertiesType }
        catch { continue }
        if ($props.Title -like "$Marker*") {
            $match = $session
            $foundFixture = $true
            if ($Operation -eq 'Absent') { break }
            if ($props.Title -ne $Title) { continue }
            if ($props.Artist -ne 'Utaloom fixture' -or $props.AlbumTitle -ne 'Windows acceptance') {
                throw 'Windows returned incorrect Utaloom metadata'
            }
            if ($Operation -in @('Playing','Paused')) {
                if ([string]$session.GetPlaybackInfo().PlaybackStatus -ne $Operation) { continue }
                if (-not (Test-WindowsCover $props.Thumbnail)) { continue }
            } elseif ($Operation -in @('Seek','Position','Progress')) {
                $timeline = $session.GetTimelineProperties()
                $durationMs = $timeline.EndTime.TotalMilliseconds
                if ($timeline.StartTime.TotalMilliseconds -ne 0 -or $durationMs -lt 59000 -or $durationMs -gt 61000 -or
                    $timeline.MinSeekTime.TotalMilliseconds -ne 0 -or $timeline.MaxSeekTime.TotalMilliseconds -ne $durationMs) { continue }
                $currentMs = $timeline.Position.TotalMilliseconds
                if ($Operation -eq 'Seek') {
                    if (-not (Await-WindowsOperation ($session.TryChangePlaybackPositionAsync($PositionMs * 10000)) ([bool]))) {
                        throw 'Windows rejected the seek command'
                    }
                } elseif ($Operation -eq 'Position' -and [Math]::Abs($currentMs - $PositionMs) -gt 200) {
                    continue
                } elseif ($Operation -eq 'Progress' -and $currentMs -lt $PositionMs) {
                    continue
                }
            } else {
                $action = switch ($Operation) {
                    Pause { $session.TryPauseAsync() }
                    Play { $session.TryPlayAsync() }
                    Next { $session.TrySkipNextAsync() }
                    Previous { $session.TrySkipPreviousAsync() }
                }
                if (-not (Await-WindowsOperation $action ([bool]))) { throw "Windows rejected $Operation" }
            }
            "PASS Windows SMTC $Operation"
            exit 0
        }
    }
    if ($Operation -eq 'Absent' -and -not $match) {
        'PASS Windows SMTC session cleared after Stop'
        exit 0
    }
    Start-Sleep -Milliseconds 250
} while ([DateTime]::UtcNow -lt $deadline)
throw "Windows media session did not reach $Operation (session count $($sessions.Count); matching fixture $foundFixture; $coverDiagnostic)"
