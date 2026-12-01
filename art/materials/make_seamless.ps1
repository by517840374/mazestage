param(
    [Parameter(Mandatory = $true)] [string] $InputPath,
    [Parameter(Mandatory = $true)] [string] $OutputPath,
    [int] $BlendPixels = 48
)

Add-Type -AssemblyName System.Drawing
$ErrorActionPreference = 'Stop'

function Mix-Color([System.Drawing.Color] $ColorA, [System.Drawing.Color] $ColorB, [double] $Weight) {
    $red = [int][math]::Round($ColorA.R * (1 - $Weight) + $ColorB.R * $Weight)
    $green = [int][math]::Round($ColorA.G * (1 - $Weight) + $ColorB.G * $Weight)
    $blue = [int][math]::Round($ColorA.B * (1 - $Weight) + $ColorB.B * $Weight)
    return [System.Drawing.Color]::FromArgb(255, $red, $green, $blue)
}

$source = [System.Drawing.Bitmap]::FromFile((Resolve-Path -LiteralPath $InputPath).Path)
try {
    if ($source.Width -ne $source.Height) { throw 'Expected a square source texture.' }
    if ($BlendPixels -lt 2 -or $BlendPixels * 2 -ge $source.Width) { throw 'BlendPixels is outside the valid range.' }
    $result = New-Object System.Drawing.Bitmap($source)
    try {
        $w = $result.Width
        $h = $result.Height
        for ($i = 0; $i -lt $BlendPixels; $i++) {
            $weight = 0.5 * (1 - $i / ($BlendPixels - 1))
            for ($y = 0; $y -lt $h; $y++) {
                $a = $source.GetPixel($i, $y)
                $b = $source.GetPixel($w - 1 - $i, $y)
                $result.SetPixel($i, $y, (Mix-Color $a $b $weight))
                $result.SetPixel($w - 1 - $i, $y, (Mix-Color $b $a $weight))
            }
        }
        $horizontal = New-Object System.Drawing.Bitmap($result)
        try {
            for ($i = 0; $i -lt $BlendPixels; $i++) {
                $weight = 0.5 * (1 - $i / ($BlendPixels - 1))
                for ($x = 0; $x -lt $w; $x++) {
                    $a = $horizontal.GetPixel($x, $i)
                    $b = $horizontal.GetPixel($x, $h - 1 - $i)
                    $result.SetPixel($x, $i, (Mix-Color $a $b $weight))
                    $result.SetPixel($x, $h - 1 - $i, (Mix-Color $b $a $weight))
                }
            }
        } finally { $horizontal.Dispose() }
        $result.Save($OutputPath, [System.Drawing.Imaging.ImageFormat]::Png)
    } finally { $result.Dispose() }
} finally { $source.Dispose() }
