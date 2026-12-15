#requires -Version 5.1
<#
.SYNOPSIS
Run host tests and build, align, sign, and verify the iQOO Direct Charge APK.
.DESCRIPTION
Use -TestOnly for pure-Java host tests (JDK only). The default build uses
a dedicated non-release key in the ignored build directory. For -Release,
set IQOO_DIRECT_CHARGE_KEYSTORE to an absolute keystore path outside this
project and set IQOO_DIRECT_CHARGE_KEY_ALIAS and IQOO_DIRECT_CHARGE_STORE_PASSWORD.
IQOO_DIRECT_CHARGE_KEY_PASSWORD and IQOO_DIRECT_CHARGE_KEYSTORE_TYPE are optional.
Release passwords are never passed on the command line. No Python, downloads,
device access, or publication are required.
#>
[CmdletBinding()]
param(
    [switch]$TestOnly,
    [switch]$Release,
    [string]$JdkHome,
    [string]$BuildTools,
    [string]$AndroidJar,
    [string]$XposedApiJar
)

Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'
$PSNativeCommandUseErrorActionPreference = $false # Check native exit codes explicitly.
if ($TestOnly -and $Release) { throw 'Choose either -TestOnly or -Release.' }
$project = $PSScriptRoot
$workspace = Split-Path -Parent $project
$toolchain = Join-Path $workspace '.apk-toolchain'
$sdk = Join-Path $workspace 'neo11-build-tools'
$minApi = 29
$build = Join-Path $project 'build'
$src = Join-Path $project 'src'
$tests = Join-Path $project 'tests'
$sep = [IO.Path]::PathSeparator

function Require-File([string]$Path, [string]$Label) {
    if (-not (Test-Path -LiteralPath $Path -PathType Leaf)) { throw "Cannot find ${Label}: $Path" }
    (Resolve-Path -LiteralPath $Path).Path
}

function Invoke-Tool([string]$Step, [string]$Executable, [string[]]$Arguments) {
    & $Executable @Arguments
    if ($LASTEXITCODE -ne 0) { throw "$Step failed (exit $LASTEXITCODE)." }
}

if (-not $JdkHome) {
    $jdkRoot = Join-Path $toolchain 'jdk'
    if (Test-Path -LiteralPath $jdkRoot -PathType Container) {
        $bundledJdk = Get-ChildItem -LiteralPath $jdkRoot -Directory -Filter 'jdk-21*' |
            Where-Object { Test-Path -LiteralPath (Join-Path $_.FullName 'bin/javac.exe') -PathType Leaf } |
            Sort-Object Name -Descending | Select-Object -First 1
        if ($bundledJdk) { $JdkHome = $bundledJdk.FullName }
    }
    if (-not $JdkHome) { $JdkHome = $env:JAVA_HOME }
}
if (-not $JdkHome) { throw 'JDK not found; pass -JdkHome or set JAVA_HOME.' }
$java = Require-File (Join-Path $JdkHome 'bin/java.exe') 'java'
$javac = Require-File (Join-Path $JdkHome 'bin/javac.exe') 'javac'
$javap = Require-File (Join-Path $JdkHome 'bin/javap.exe') 'javap'

if ($Release) {
    foreach ($name in @('IQOO_DIRECT_CHARGE_KEYSTORE', 'IQOO_DIRECT_CHARGE_KEY_ALIAS', 'IQOO_DIRECT_CHARGE_STORE_PASSWORD')) {
        if (-not [Environment]::GetEnvironmentVariable($name)) { throw "-Release requires environment variable $name." }
    }
    if ($env:IQOO_DIRECT_CHARGE_KEYSTORE -notmatch '^(?:[A-Z]:[/\\]|[/\\]{2}[^/\\]+[/\\][^/\\]+[/\\])') {
        throw 'IQOO_DIRECT_CHARGE_KEYSTORE must be an absolute path outside the project.'
    }
    $keystore = Require-File $env:IQOO_DIRECT_CHARGE_KEYSTORE 'release keystore'
    $projectPrefix = [IO.Path]::GetFullPath($project).TrimEnd('\') + '\'
    if ($keystore.StartsWith($projectPrefix, [StringComparison]::OrdinalIgnoreCase)) {
        throw 'The release keystore must be outside the project (including its build directory).'
    }
}

$work = Join-Path $build ('work-' + [guid]::NewGuid().ToString('N'))
New-Item -ItemType Directory -Path $work -Force | Out-Null
try {
    $testSources = @(Get-ChildItem -LiteralPath $tests -Recurse -File -Filter '*.java' | Sort-Object FullName)
    if ($testSources.Count -eq 0) { throw "No Java host tests found under $tests." }
    $testClasses = Join-Path $work 'test-classes'
    New-Item -ItemType Directory -Path $testClasses | Out-Null
    # Only compile the pure-Java production dependencies that the host tests use.
    Invoke-Tool 'Host test compilation' $javac (@('--release', '8', '-Xlint:-options', '-encoding', 'UTF-8', '-proc:none',
        '-classpath', $testClasses, '-sourcepath', "$src$sep$tests", '-d', $testClasses) + $testSources.FullName)
    $testCount = 0
    foreach ($file in $testSources) {
        $relative = $file.FullName.Substring($tests.Length + 1)
        $className = ($relative -replace '\.java$', '') -replace '[/\\]', '.'
        # Test files follow their package path; ignore helpers without main methods.
        if (-not (Test-Path -LiteralPath (Join-Path $testClasses ($relative -replace '\.java$', '.class')) -PathType Leaf)) { continue }
        $methods = @(Invoke-Tool "Inspecting test $className" $javap @('-public', '-classpath', $testClasses, $className))
        if ($methods -cmatch '^\s+public static (?:final )?void main\(java\.lang\.String(?:\[\]|\.\.\.)\)(?: throws [^;]+)?;$') {
            Write-Host "Running $className"
            Invoke-Tool "Host test $className" $java @('-ea', '-cp', $testClasses, $className)
            $testCount++
        }
    }
    if ($testCount -eq 0) { throw 'No public static void main(String[]) found in host test classes.' }
    Write-Host "Host tests passed: $testCount"
    if ($TestOnly) { return }

    if (-not $BuildTools) { $BuildTools = Join-Path $sdk 'build-tools/android-15' }
    if (-not $AndroidJar) { $AndroidJar = Join-Path $sdk 'platform/android-35/android.jar' }
    if (-not $XposedApiJar) { $XposedApiJar = Join-Path $toolchain 'libxposed-api-102.jar' }
    $android = Require-File $AndroidJar 'Android platform JAR'
    $apiJar = Require-File $XposedApiJar 'libxposed API 102 JAR'
    $aapt2 = Require-File (Join-Path $BuildTools 'aapt2.exe') 'aapt2'
    $d8 = Require-File (Join-Path $BuildTools 'lib/d8.jar') 'D8'
    $apksigner = Require-File (Join-Path $BuildTools 'lib/apksigner.jar') 'apksigner'
    $zipalign = Require-File (Join-Path $BuildTools 'zipalign.exe') 'zipalign'
    $manifest = Require-File (Join-Path $project 'AndroidManifest.xml') 'Android manifest'
    $archiveTool = Require-File (Join-Path $project 'tools/ApkArchive.java') 'APK archive helper'
    $metadata = Join-Path $project 'assets/xposed/META-INF/xposed'

    $gen = Join-Path $work 'generated'
    $classes = Join-Path $work 'classes'
    $dex = Join-Path $work 'dex'
    New-Item -ItemType Directory -Path $gen, $classes, $dex | Out-Null
    $compiled = Join-Path $work 'resources.zip'
    $linked = Join-Path $work 'resources.apk'
    Invoke-Tool 'AAPT2 resource compilation' $aapt2 @('compile', '--dir', (Join-Path $project 'res'), '-o', $compiled)
    Invoke-Tool 'AAPT2 linking' $aapt2 @('link', '-I', $android, '--manifest', $manifest, '--java', $gen, '-o', $linked, $compiled)
    $sources = @(Get-ChildItem -LiteralPath $src -Recurse -File -Filter '*.java' | Sort-Object FullName)
    if ($sources.Count -eq 0) { throw "No Java production sources found under $src." }
    $generated = @(Get-ChildItem -LiteralPath $gen -Recurse -File -Filter '*.java' | Sort-Object FullName | ForEach-Object FullName)
    Invoke-Tool 'APK Java compilation' $javac (@('--release', '8', '-Xlint:-options', '-encoding', 'UTF-8', '-proc:none',
        '-cp', "$android$sep$apiJar", '-d', $classes) + $sources.FullName + $generated)
    $bytecode = @(Get-ChildItem -LiteralPath $classes -Recurse -File -Filter '*.class' | Sort-Object FullName | ForEach-Object FullName)
    Invoke-Tool 'D8 dexing' $java (@('-cp', $d8, 'com.android.tools.r8.D8', '--release', '--min-api', $minApi,
        '--lib', $android, '--classpath', $apiJar, '--output', $dex) + $bytecode)

    $unsigned = Join-Path $work 'unsigned.apk'
    $aligned = Join-Path $work 'aligned.apk'
    $signed = Join-Path $work 'signed.apk'
    Invoke-Tool 'APK packing' $java @($archiveTool, 'pack', $linked, $dex, $metadata, $classes, $unsigned)
    Invoke-Tool 'APK alignment' $zipalign @('-P', '16', '4', $unsigned, $aligned)

    if ($Release) {
        $keyPasswordVariable = 'IQOO_DIRECT_CHARGE_STORE_PASSWORD'
        if ($env:IQOO_DIRECT_CHARGE_KEY_PASSWORD) { $keyPasswordVariable = 'IQOO_DIRECT_CHARGE_KEY_PASSWORD' }
        $keyOptions = @('--ks', $keystore, '--ks-key-alias', $env:IQOO_DIRECT_CHARGE_KEY_ALIAS,
            '--ks-pass', 'env:IQOO_DIRECT_CHARGE_STORE_PASSWORD', '--key-pass', "env:$keyPasswordVariable")
        if ($env:IQOO_DIRECT_CHARGE_KEYSTORE_TYPE) { $keyOptions += @('--ks-type', $env:IQOO_DIRECT_CHARGE_KEYSTORE_TYPE) }
        $output = Join-Path $build 'IqooDirectCharge-release.apk'
    } else {
        $testKey = Join-Path $build 'iqoo-direct-charge-test.p12'
        $testAlias = 'iqoo-direct-charge-local-test'
        $testPassword = 'local-test-only' # Public password for the non-production key.
        if (-not (Test-Path -LiteralPath $testKey -PathType Leaf)) {
            $keytool = Require-File (Join-Path $JdkHome 'bin/keytool.exe') 'keytool'
            $newKey = Join-Path $work 'new-test.p12'
            Invoke-Tool 'Local test key generation' $keytool @('-genkeypair', '-noprompt', '-keystore', $newKey,
                '-storetype', 'PKCS12', '-alias', $testAlias, '-storepass', $testPassword, '-keypass', $testPassword,
                '-keyalg', 'RSA', '-keysize', '2048', '-validity', '3650', '-dname', 'CN=iQOO Direct Charge Local Test')
            try { [IO.File]::Move($newKey, $testKey) } catch [IO.IOException] {
                if (-not (Test-Path -LiteralPath $testKey -PathType Leaf)) { throw }
            }
        }
        $keyOptions = @('--ks', $testKey, '--ks-type', 'PKCS12', '--ks-key-alias', $testAlias,
            '--ks-pass', "pass:$testPassword", '--key-pass', "pass:$testPassword")
        $output = Join-Path $build 'IqooDirectCharge-test.apk'
    }

    Invoke-Tool 'APK signing' $java (@('-jar', $apksigner, 'sign', '--min-sdk-version', $minApi,
        '--v1-signing-enabled', 'false', '--v2-signing-enabled', 'true', '--v3-signing-enabled', 'true',
        '--v4-signing-enabled', 'false', '--out', $signed) + $keyOptions + @($aligned))
    # Check down to API 24 to exercise v2 as well as v3; the app still requires API 29.
    $signatures = @(Invoke-Tool 'APK signature verification' $java @('-jar', $apksigner, 'verify', '--verbose',
        '--min-sdk-version', '24', '--print-certs', $signed))
    $signatures | Write-Output
    foreach ($scheme in @('v2', 'v3')) {
        if (-not ($signatures -cmatch "^Verified using $scheme scheme \([^)]*\): true$")) { throw "APK is missing verified $scheme signing." }
    }
    Invoke-Tool 'Signed APK alignment check' $zipalign @('-c', '-P', '16', '4', $signed)
    Invoke-Tool 'Signed APK archive check' $java @($archiveTool, 'verify', $signed, $dex, $metadata, $classes)
    $badging = @(Invoke-Tool 'APK manifest inspection' $aapt2 @('dump', 'badging', $signed))
    if (-not ($badging -cmatch "^(?:minSdkVersion|sdkVersion):'$minApi'$")) { throw "Expected APK minSdkVersion $minApi." }
    $badging | Where-Object { $_ -cmatch '^(package:|minSdkVersion:|sdkVersion:|targetSdkVersion:)' } | Write-Output
    # Write verified bytes without ReplaceFile, which can require permission to merge file ACLs.
    [IO.File]::Copy($signed, $output, $true)
    $hash = (Get-FileHash -LiteralPath $output -Algorithm SHA256).Hash
    if ($hash -cne (Get-FileHash -LiteralPath $signed -Algorithm SHA256).Hash) { throw 'Build output differs from the verified APK.' }
    Write-Output "Built: $output"
    Write-Output "SHA-256: $hash"
} finally {
    Remove-Item -LiteralPath $work -Recurse -Force -ErrorAction SilentlyContinue
}
