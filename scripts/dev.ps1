param(
    [string]$JavaHome = 'C:\Program Files\Microsoft\jdk-17.0.7.7-hotspot',
    [ValidateSet('build', 'runClient')]
    [string]$Task = 'build'
)

$ErrorActionPreference = 'Stop'
$projectDir = Split-Path -Parent $PSScriptRoot
$java = Join-Path $JavaHome 'bin\java.exe'
if (-not (Test-Path -LiteralPath $java)) {
    throw "JDK 17 not found at $JavaHome"
}

$env:JAVA_HOME = $JavaHome
$env:Path = "$JavaHome\bin;$env:Path"

Push-Location $projectDir
try {
    & .\gradlew.bat $Task
    exit $LASTEXITCODE
}
finally {
    Pop-Location
}
