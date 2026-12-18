param(
    [string]$Maven = 'mvn',
    [string]$Java = 'java',
    [string]$Settings,
    [string]$OutputFile = 'target/jmh.json'
)

$ErrorActionPreference = 'Stop'
Push-Location (Split-Path -Parent $PSScriptRoot)
try {
    $mavenArgs = @('-B', 'test-compile', 'dependency:build-classpath',
        '-Dmdep.outputFile=target/jmh-classpath.txt', '-DincludeScope=test')
    if ($Settings) {
        $mavenArgs = @('-s', $Settings) + $mavenArgs
    }
    & $Maven @mavenArgs
    if ($LASTEXITCODE -ne 0) {
        throw 'Maven could not compile the benchmarks'
    }

    $separator = [IO.Path]::PathSeparator
    $dependencies = (Get-Content -LiteralPath 'target/jmh-classpath.txt' -Raw).Trim()
    $classPath = @('target/test-classes', 'target/classes', $dependencies) -join $separator
    $outputDir = Split-Path -Parent $OutputFile
    if ($outputDir) {
        New-Item -ItemType Directory -Force -Path $outputDir | Out-Null
    }

    & $Java -cp $classPath org.openjdk.jmh.Main CbrParsingBenchmark -f 2 -t 1 -wi 3 -w 500ms -i 5 -r 500ms -prof gc -rf json -rff $OutputFile
    if ($LASTEXITCODE -ne 0) {
        throw 'The benchmark did not complete'
    }
}
finally {
    Pop-Location
}
