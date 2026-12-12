param(
    [Parameter(Mandatory)][ValidateSet('Playing', 'Paused', 'Pause', 'Play', 'Next', 'Previous', 'Absent')][string] $Operation,
    [Parameter(Mandatory)][string] $Title,
    [Parameter(Mandatory)][string] $Marker
)

$ErrorActionPreference = 'Stop'
Add-Type -AssemblyName System.Runtime.WindowsRuntime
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
throw "Windows media session did not reach $Operation (session count $($sessions.Count); matching fixture $foundFixture)"
