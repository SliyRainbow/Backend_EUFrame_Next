param(
    [Parameter(Mandatory=$true)][string]$Jar,
    [Parameter(Mandatory=$true)][string]$EnvironmentFile
)
$ErrorActionPreference = 'Stop'
$jarPath = (Resolve-Path -LiteralPath $Jar).Path
$configPath = (Resolve-Path -LiteralPath $EnvironmentFile).Path
# Explicit profile: invoking the JAR elsewhere cannot silently enable development defaults.
& java '-Dspring.profiles.active=dev' "-Deuframe.env-file=$configPath" -jar $jarPath
exit $LASTEXITCODE
