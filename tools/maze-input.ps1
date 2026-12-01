[CmdletBinding()]
param(
    [Parameter(Mandatory, Position = 0)]
    [ValidateSet('SwitchLayer', 'Reset', 'MoveForward', 'MoveBack', 'MoveLeft', 'MoveRight')]
    [string]$Command,

    [string]$Device = 'emulator-5554',

    [ValidateRange(1, 10000)]
    [int]$DurationMs = 800
)

$movementKey = @{
    MoveForward = 'KEYCODE_DPAD_UP'
    MoveBack = 'KEYCODE_DPAD_DOWN'
    MoveLeft = 'KEYCODE_DPAD_LEFT'
    MoveRight = 'KEYCODE_DPAD_RIGHT'
}[$Command]

if ($movementKey) {
    & pico-cli shell input keyevent --duration $DurationMs $movementKey --device $Device
    if ($LASTEXITCODE -ne 0) { throw "Could not send $movementKey to $Device." }
    return
}

$mazePackage = 'com.example.mazestage'
$binding = @{
    SwitchLayer = @{ Key = 'KEYCODE_F6'; Action = 'SWITCH_LAYER' }
    Reset = @{ Key = 'KEYCODE_F7'; Action = 'RESET' }
}[$Command]

function Get-LatestMazeKeyboardResult {
    $lines = & pico-cli app logcat --device $Device --package $mazePackage --tag MazeStage --lines 20 --regex 'input_command source=keyboard'
    if ($LASTEXITCODE -ne 0) { throw "Could not read MazeStage logs on $Device." }
    $lines | Where-Object { $_ -match 'input_command source=keyboard' } | Select-Object -Last 1
}

$previous = Get-LatestMazeKeyboardResult
& pico-cli shell input keyevent $binding.Key --device $Device
if ($LASTEXITCODE -ne 0) { throw "Could not send $($binding.Key) to $Device." }

$deadline = (Get-Date).AddSeconds(15)
do {
    $result = Get-LatestMazeKeyboardResult
    if ($result -and $result -ne $previous -and $result -match "command=$($binding.Action) ") {
        if ($result -notmatch 'applied=true') { throw "MazeStage received the key but did not apply it. $result" }
        $result
        return
    }
    Start-Sleep -Milliseconds 250
} while ((Get-Date) -lt $deadline)

throw "MazeStage did not acknowledge $($binding.Key). Open a level in the foreground Debug build on $Device."
