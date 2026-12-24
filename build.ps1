param(
    [ValidateSet('Build', 'Maintenance', 'Smoke', 'Check', 'Test', 'Package', 'Installer', 'Run', 'Demo')]
    [string]$Task = 'Build',
    [string]$Jdk = $env:JAVA_HOME,
    [string]$ImageDirectory = 'dist\Fish',
    [switch]$DedicatedTestDesktop,
    # Run every fixture and list all failures at the end, instead of stopping at the first.
    [switch]$KeepGoing
)
$ErrorActionPreference = 'Stop'
Set-Location $PSScriptRoot
$version = '0.11.0'
# Who is offered this release from an update folder: beta = people whose update channel includes betas, stable = everyone.
$channel = 'beta'
$image = $ExecutionContext.SessionState.Path.GetUnresolvedProviderPathFromPSPath($ImageDirectory)
$distribution = Split-Path -Parent $image
if ((Split-Path -Leaf $image) -ne 'Fish') { throw 'ImageDirectory must end in Fish (the jpackage application name).' }
$manifest = Import-PowerShellDataFile .\tools.psd1
if (-not $Jdk) {
    $candidate = Join-Path $PSScriptRoot ('.tools\' + $manifest.Jdk.Directory)
    if (Test-Path "$candidate\bin\javac.exe") { $Jdk = $candidate }
}
if (-not $Jdk -or -not (Test-Path "$Jdk\bin\javac.exe")) {
    throw 'JDK 25 required. Set JAVA_HOME or run .\scripts\bootstrap.ps1.'
}
$fxLib = Join-Path $PSScriptRoot ('.tools\' + $manifest.JavafxSdk.Directory + '\lib')
if (-not (Test-Path "$fxLib\javafx.controls.jar")) {
    & "$PSScriptRoot\scripts\prepare-tools.ps1" -Kind JavafxSdk
}
$fxJmods = Join-Path $PSScriptRoot ('.tools\' + $manifest.JavafxJmods.Directory)
if ($Task -eq 'Package' -and -not (Test-Path "$fxJmods\javafx.controls.jmod")) {
    & "$PSScriptRoot\scripts\prepare-tools.ps1" -Kind JavafxJmods
}
$fxModules = 'javafx.base,javafx.controls,javafx.graphics,javafx.swing'
$fxJvmArgs = @(
    '--enable-native-access=javafx.graphics,ALL-UNNAMED',
    '-Djavafx.enablePreview=true',
    '-Djavafx.suppressPreviewWarning=true',
    '--module-path', $fxLib,
    '--add-modules', $fxModules
)
if ($Task -eq 'Installer') {
    $executable=Join-Path $image 'Fish.exe'
    if (-not (Test-Path -LiteralPath $executable)) { throw 'Build the application first: .\build.ps1 Package' }
    if ((Get-Item -LiteralPath $executable).VersionInfo.ProductVersion -ne $version) {
        throw "Application image is not Fish $version. Package first, or select its matching -ImageDirectory."
    }
    & "$PSScriptRoot\scripts\build-installer.ps1" -Jdk $Jdk -Image $image -Version $version
    Copy-Item Install-Fish.ps1,Uninstall-Fish.ps1,Publish-FishUpdate.ps1,ADMIN.md $distribution -Force
    & "$PSScriptRoot\scripts\sign-files.ps1" -Path (Join-Path $distribution 'Install-Fish.ps1'),(Join-Path $distribution 'Uninstall-Fish.ps1'),
        (Join-Path $distribution 'Publish-FishUpdate.ps1')
    $portable = Join-Path $distribution "Fish-$version-windows-x64.zip"
    $stagedZip = Join-Path $distribution ("Fish-portable-" + [guid]::NewGuid().ToString('N') + '.zip')
    try {
        # Windows tar can read shared source files without the exclusive-sharing failures of Compress-Archive.
        & (Join-Path ([Environment]::SystemDirectory) 'tar.exe') -a -c -f $stagedZip -C $distribution Fish
        if ($LASTEXITCODE -ne 0) { throw 'Could not archive the Fish application image.' }
        Move-Item -LiteralPath $stagedZip -Destination $portable -Force
    } finally {
        if (Test-Path -LiteralPath $stagedZip) { Remove-Item -LiteralPath $stagedZip -Force }
    }
    $checksums = foreach ($file in @("Fish-$version-setup.exe","Fish-$version-windows-x64.zip",'Fish-source.zip','Install-Fish.ps1','Uninstall-Fish.ps1','Publish-FishUpdate.ps1')) {
        (Get-FileHash (Join-Path $distribution $file) -Algorithm SHA256).Hash.ToLowerInvariant() + '  ' + $file
    }
    [IO.File]::WriteAllLines((Join-Path $distribution 'SHA256SUMS.txt'),$checksums,[Text.UTF8Encoding]::new($false))
    # For anyone who serves updates from a folder instead of GitHub: this release as that folder holds it,
    # made from the finished (and, with a certificate, signed) setup.
    $drop = Join-Path $distribution 'update-share'
    if (Test-Path -LiteralPath (Join-Path $drop $version)) { Remove-Item -LiteralPath (Join-Path $drop $version) -Recurse -Force }
    $dropArguments = @{ Setup = (Join-Path $distribution "Fish-$version-setup.exe"); Output = $drop; Channel = $channel }
    if (Test-Path -LiteralPath RELEASE-NOTES.md) { $dropArguments.Notes = 'RELEASE-NOTES.md' }
    & "$PSScriptRoot\scripts\new-update-drop.ps1" @dropArguments
    Write-Host "Fish $version installer, per-user installation script, portable ZIP and update-folder drop ready."
    return
}
if (-not (Test-Path 'vendor\tn5250j\src')) {
    & git submodule update --init --recursive
    if ($LASTEXITCODE -ne 0) { throw 'Could not retrieve pinned TN5250J source.' }
}
$pin = if (Test-Path 'vendor\tn5250j\.git') { & git -C vendor\tn5250j rev-parse HEAD }
       elseif (Test-Path 'vendor\tn5250j\REVISION') { (Get-Content vendor\tn5250j\REVISION -Raw).Trim() }
       else { throw 'Core provenance missing: initialize the submodule or use the complete source distribution.' }
if ($pin -ne 'd160492db8adec5d7cf309c6f4feefa162e6565d') { throw 'Unexpected emulator core revision.' }
foreach ($directory in @('build\classes','build\generated','build\test-classes','build\package-input','build\runtime')) {
    $resolved = Join-Path $PSScriptRoot $directory
    if (Test-Path $resolved) { Remove-Item -LiteralPath $resolved -Recurse -Force }
}
New-Item -ItemType Directory -Force build\classes,build\generated,dist | Out-Null
$binaryDir = Join-Path $PSScriptRoot 'dist'
$native = Join-Path $PSScriptRoot 'build\fish-native.dll'
if ($Task -eq 'Package') {
    $binaryDir = (New-Item -ItemType Directory -Force build\package-input).FullName
    $native = Join-Path $binaryDir 'fish-native.dll'
}
& "$PSScriptRoot\scripts\prepare-core.ps1"
& "$PSScriptRoot\scripts\build-native.ps1" -Jdk $Jdk -Library $native -Test:($Task -in @('Smoke','Check','Test'))
$sources = @(
    Get-ChildItem src -Recurse -Filter *.java
    Get-ChildItem build\generated -Recurse -Filter *.java
) | ForEach-Object { '"' + $_.FullName.Replace('\','\\') + '"' }
$sourceList = Join-Path $PSScriptRoot 'build\sources.txt'
[IO.File]::WriteAllLines($sourceList, $sources, [Text.UTF8Encoding]::new($false))
& "$Jdk\bin\javac.exe" --release 25 -encoding UTF-8 -Xlint:unchecked,-deprecation,-removal --module-path $fxLib --add-modules $fxModules -d build\classes "@$sourceList"
if ($LASTEXITCODE -ne 0) { throw 'Compilation failed.' }
Copy-Item MANUAL.md build\classes
& "$Jdk\bin\java.exe" @fxJvmArgs -cp build\classes fish.Main --config schema --file build\classes\CONFIG-SCHEMA.json
if ($LASTEXITCODE -ne 0) { throw 'Configuration catalog generation failed.' }
Copy-Item build\classes\CONFIG-SCHEMA.json CONFIG-SCHEMA.json -Force
& "$Jdk\bin\jar.exe" --create --file (Join-Path $binaryDir 'Fish.jar') --main-class fish.Main -C build\classes .
if ($LASTEXITCODE -ne 0) { throw 'JAR creation failed.' }
Copy-Item scripts\credential-store.ps1 (Join-Path $binaryDir 'credential-store.ps1') -Force
if ($Task -ne 'Package') { Copy-Item $native (Join-Path $binaryDir 'fish-native.dll') -Force }
Copy-Item vendor\tn5250j\LICENSE (Join-Path $binaryDir 'COPYING-TN5250J') -Force
if ($Task -eq 'Maintenance' -or $Task -eq 'Smoke' -or $Task -eq 'Test' -or $Task -eq 'Check') {
    $testFiles = Get-ChildItem tests -Recurse -Filter *.java
    $testSources = $testFiles | ForEach-Object { '"' + $_.FullName.Replace('\','\\') + '"' }
    [IO.File]::WriteAllLines((Join-Path $PSScriptRoot 'build\tests.txt'), $testSources, [Text.UTF8Encoding]::new($false))
    & "$Jdk\bin\javac.exe" --release 25 -encoding UTF-8 -Xlint:-deprecation,-removal --module-path $fxLib --add-modules $fxModules -cp build\classes -d build\test-classes '@build\tests.txt'
    if ($LASTEXITCODE -ne 0) { throw 'Test compilation failed.' }
    # One fixture class per JVM. A failure stops the run unless -KeepGoing asks for every result.
    $failures = [Collections.Generic.List[string]]::new()
    function Fixture([string]$Class,[string]$Failure,[string[]]$Arguments=@(),[string[]]$Jvm=@()) {
        & "$Jdk\bin\java.exe" -ea '-Dfish.testMode=true' @Jvm @fxJvmArgs -cp 'build\classes;build\test-classes' $Class @Arguments
        if ($LASTEXITCODE -eq 0) { return }
        if (-not $KeepGoing) { throw $Failure }
        $failures.Add($Failure)
        Write-Warning $Failure
    }
    function Finish([string]$Summary) {
        if ($failures.Count) { throw ("{0} fixture(s) failed:`n  {1}" -f $failures.Count,($failures -join "`n  ")) }
        if ($Summary) { Write-Host $Summary }
    }
    Fixture fish.ui.StartupQueueNoticeSmoke 'Experimental startup queue notice fixture failed.'
    Fixture fish.ui.FunctionKeyHintsSmoke 'Clickable function-key label fixture failed.'
    Fixture fish.ui.StartupQueueNoticeSmoke 'ACS-style paste fixture failed.' -Arguments '--overlay-paste-only'
    Fixture fish.ui.StartupQueueNoticeSmoke 'Terminal keyboard buffering and mouse fixture failed.' -Arguments '--terminal-input-only'
    Fixture fish.ui.StartupQueueNoticeSmoke 'Rejected host key recovery fixture failed.' -Arguments '--aid-error-only'
    Fixture fish.ui.SettingsTerminalPreviewSmoke 'Settings preview fixture failed.'
    Fixture fish.ui.TerminalLinksSmoke 'Clickable web link fixture failed.'
    # The profile list shows a row's delete button only under the pointer; setting a hover state offscreen needs this open.
    Fixture fish.ui.ProfilesListSmoke 'Profiles list fixture failed.' -Jvm '--add-opens','javafx.graphics/javafx.scene=ALL-UNNAMED'
    Fixture fish.model.WorkspaceRepairSmoke 'Workspace repair fixture failed.'
    Fixture fish.ui.ZeroTenFeaturesSmoke 'Script installer fixture failed.' -Arguments '--install-scripts-only'
    Fixture fish.ui.RepairNoticeSmoke 'Repaired-settings notice fixture failed.'
    Fixture fish.ui.RolloutSmoke 'Log file and settings transfer fixture failed.'
    Fixture fish.ui.ZeroElevenSmoke 'Menus, Settings history, profile list and pane information fixture failed.'
    Fixture fish.ui.PrintSmoke 'Print layout, paper and print window fixture failed.'
    Fixture fish.update.GitHubUpdatesSmoke 'GitHub and update-folder source fixture failed.'
    Fixture fish.ui.UpdateSourceSmoke 'Update source choice fixture failed.'
    if ($DedicatedTestDesktop) {
        Fixture fish.ui.ShortcutPlacementSmoke 'Native shortcut placement fixture failed.' -Jvm '-Dfish.test.kiosk=false'
    }
    if ($Task -eq 'Maintenance') {
        foreach ($fixture in @('fish.Tests','fish.update.MaintenanceSmoke','fish.ui.NoticeSmoke','fish.ui.MaintenanceUiSmoke','fish.ui.KeyboardPreferencesSmoke','fish.ui.SettingsTutorialSmoke','fish.LaunchBrokerSmoke','fish.ui.WindowRevisionSmoke','fish.ui.LayoutFeatureSmoke','fish.ui.ShortcutRefinementSmoke','fish.ui.UsabilityIterationSmoke','fish.ui.SimplePaneSmoke','fish.ui.CursorRenderingSmoke','fish.ui.BetaSettingsSmoke','fish.ui.BetaRecoverySmoke','fish.ui.BetaUiSmoke','fish.ui.ZeroTenFeaturesSmoke')) {
            $fixtureArgs=@()
            if ($fixture -eq 'fish.Tests') { $fixtureArgs+='--protocol-only' }
            Fixture $fixture "Noninteractive maintenance fixture failed: $fixture" -Arguments $fixtureArgs
        }
        Finish 'Maintenance checks complete; no visible windows, clipboard, credentials, real-host connections or installer execution.'
        return
    }
    if ($Task -ne 'Smoke') {
        $testArgs=@()
        if ($Task -eq 'Check') { $testArgs+='--core-only' }
        if ($Task -eq 'Test' -and $DedicatedTestDesktop) { $testArgs+='--desktop-robot' }
        Fixture fish.Tests 'Tests failed.' -Arguments $testArgs
    } else {
        Fixture fish.Tests 'Protocol/model fixtures failed.' -Arguments '--protocol-only'
    }
    Fixture fish.ui.KerberosSmoke 'Kerberos fixture checks failed.'
    Fixture fish.ui.UsabilitySmoke 'Usability smoke checks failed.'
    Fixture fish.FishSmoke 'Fish smoke checks failed.'
    Fixture fish.StreamliningSmoke 'Streamlining smoke checks failed.'
    Fixture fish.CustomizationSmoke 'Customization smoke checks failed.'
    Fixture fish.ui.ChromeConsistencySmoke 'Chrome consistency smoke checks failed.'
    Fixture fish.ui.RefinementSmoke 'Interaction refinement smoke checks failed.'
    Fixture fish.ui.DpiAndLatencySmoke 'DPI 1px border and latency smoke checks failed.'
    Fixture fish.ui.ZeroTenFeaturesSmoke "Fish $version feature and stress checks failed."
    if ($Task -eq 'Test') {
        Fixture fish.DesktopRendering 'Desktop rendering/window tests failed.'
        Fixture fish.DesktopRendering 'Opt-in effect resize/window tests failed.' -Jvm '-Dfish.effect=Soft glow'
    }
    Finish ''
}
if ($Task -eq 'Package') {
    if (Test-Path -LiteralPath $image) { throw 'Application image exists. Close/preserve it first, or use -ImageDirectory dist\Fish-VERSION\Fish for a side-by-side build.' }
    New-Item -ItemType Directory -Force build\package-input | Out-Null
    Copy-Item Install-Fish.ps1,Uninstall-Fish.ps1,README.md,MANUAL.md,ADMIN.md,AI-CONFIG.md,CONFIG-SCHEMA.json,COMPATIBILITY.md,LICENSE,NOTICE build\package-input -Force
    # Debug symbols for the native bridge stay with the build, not in what people install.
    if (Test-Path -LiteralPath build\package-input\fish-native.pdb) { Move-Item -LiteralPath build\package-input\fish-native.pdb -Destination build\fish-native.pdb -Force }
    & "$Jdk\bin\java.exe" @fxJvmArgs -cp build\classes fish.ui.FishIcon build\Fish.ico
    if ($LASTEXITCODE -ne 0) { throw 'Fish icon generation failed.' }
    New-Item -ItemType Directory -Force (Split-Path -Parent $image) | Out-Null
    $jmodPath = "$Jdk\jmods;$fxJmods"
    $runtimeModules = 'java.base,java.desktop,java.xml,java.logging,java.net.http,jdk.crypto.ec,jdk.charsets,javafx.base,javafx.controls,javafx.graphics,javafx.swing'
    if (Test-Path -LiteralPath build\runtime) { Remove-Item -LiteralPath build\runtime -Recurse -Force }
    & "$Jdk\bin\jlink.exe" --module-path $jmodPath --add-modules $runtimeModules `
        '--add-options=--add-modules=ALL-SYSTEM' `
        --compress zip-6 --no-header-files --no-man-pages --generate-cds-archive --output build\runtime
    if ($LASTEXITCODE -ne 0) { throw 'Custom runtime image creation failed.' }
    # Fish always runs with compressed object pointers, so the second class archive is never read; the import
    # library is only for building native code against the JVM.
    Remove-Item -LiteralPath build\runtime\bin\server\classes_nocoops.jsa,build\runtime\lib\jvm.lib -Force -ErrorAction SilentlyContinue
    & "$Jdk\bin\jpackage.exe" --type app-image --name Fish --app-version $version --icon build\Fish.ico `
        --input build\package-input --main-jar Fish.jar --main-class fish.Main `
        --dest (Split-Path -Parent $image) --vendor Fish `
        --runtime-image build\runtime `
        --java-options '-Xmx512m' `
        --java-options '-XX:+IgnoreUnrecognizedVMOptions' `
        --java-options '-XX:AOTCache=$APPDIR\Fish.aot' `
        --java-options '--enable-native-access=javafx.graphics,ALL-UNNAMED' `
        --java-options '-Djavafx.enablePreview=true' `
        --java-options '-Djavafx.suppressPreviewWarning=true' `
        --java-options '--add-modules=javafx.base,javafx.controls,javafx.graphics,javafx.swing'
    if ($LASTEXITCODE -ne 0) { throw 'Application packaging failed.' }
    $aotConf = Join-Path $PSScriptRoot 'build\Fish.aotconf'
    $aotFile = Join-Path $image 'app\Fish.aot'
    $packagedJava = Join-Path $image 'runtime\bin\java.exe'
    $packagedJar = Join-Path $image 'app\Fish.jar'
    # Normalize Fish.jar timestamp to an exact 2-second DOS boundary so ZIP/MSI extraction preserves Fish.aot path validation.
    $jarItem = Get-Item -LiteralPath $packagedJar
    $nowLocal = Get-Date
    $normalizedWriteTime = [DateTime]::new($nowLocal.Year, $nowLocal.Month, $nowLocal.Day, $nowLocal.Hour, $nowLocal.Minute, ($nowLocal.Second - ($nowLocal.Second % 2)), [DateTimeKind]::Local)
    $jarItem.LastWriteTime = $normalizedWriteTime
    $aotJvmOpts = @(
        '-Xmx512m',
        '--enable-native-access=javafx.graphics,ALL-UNNAMED',
        '-Djavafx.enablePreview=true',
        '-Djavafx.suppressPreviewWarning=true',
        '--add-modules=javafx.base,javafx.controls,javafx.graphics,javafx.swing'
    )
    # Stage AOT recording/creation in a temporary directory that is deleted immediately afterward.
    # This guarantees the build-time path inside Fish.aot never exists at runtime, even on the build machine,
    # so every test exercises Fish with AOT-linked classes active and CodeSource.getLocation() == null.
    $aotStageRoot = Join-Path $PSScriptRoot 'build\aot-stage'
    $aotStageImage = Join-Path $aotStageRoot 'Fish'
    if (Test-Path -LiteralPath $aotStageRoot) { Remove-Item -LiteralPath $aotStageRoot -Recurse -Force }
    if (Test-Path -LiteralPath $aotConf) { Remove-Item -LiteralPath $aotConf -Force }
    try {
        New-Item -ItemType Directory -Force -Path $aotStageRoot | Out-Null
        Copy-Item -LiteralPath $image -Destination $aotStageImage -Recurse -Force
        $stagedJava = Join-Path $aotStageImage 'runtime\bin\java.exe'
        $stagedJar = Join-Path $aotStageImage 'app\Fish.jar'
        $stagedAot = Join-Path $aotStageImage 'app\Fish.aot'
        (Get-Item -LiteralPath $stagedJar).LastWriteTimeUtc = $jarItem.LastWriteTimeUtc
        & $stagedJava @aotJvmOpts -XX:AOTMode=record "-XX:AOTConfiguration=$aotConf" "-Djava.class.path=$stagedJar" fish.Main --aot-warmup
        if ($LASTEXITCODE -eq 0 -and (Test-Path -LiteralPath $aotConf)) {
            & $stagedJava @aotJvmOpts -XX:AOTMode=create "-XX:AOTConfiguration=$aotConf" "-XX:AOTCache=$stagedAot" "-Djava.class.path=$stagedJar"
            if ($LASTEXITCODE -eq 0 -and (Test-Path -LiteralPath $stagedAot)) {
                Move-Item -LiteralPath $stagedAot -Destination $aotFile -Force
            } else {
                Write-Warning 'AOT cache creation returned non-zero; falling back to bundled CDS archive.'
            }
            Remove-Item -LiteralPath $aotConf -Force -ErrorAction SilentlyContinue
        } else {
            Write-Warning 'AOT training pass skipped; falling back to bundled CDS archive.'
        }
    } finally {
        if (Test-Path -LiteralPath $aotStageRoot) { Remove-Item -LiteralPath $aotStageRoot -Recurse -Force }
    }
    if (Test-Path -LiteralPath $aotFile) {
        $aotProbe = & $packagedJava -Xlog:aot @aotJvmOpts "-XX:AOTCache=$aotFile" "-Djava.class.path=$packagedJar" fish.Main --help 2>&1 | Out-String
        if ($LASTEXITCODE -ne 0 -or $aotProbe -notmatch 'Using AOT-linked classes:\s*true') {
            throw "Packaged Fish.aot verification failed after deleting build\aot-stage:`n$aotProbe"
        }
    }
    & "$PSScriptRoot\scripts\set-launcher-encoding.ps1" -Executable (Join-Path $image 'Fish.exe')
    Copy-Item scripts\Fish-config.cmd,Install-Fish.ps1,Uninstall-Fish.ps1 $image -Force
    # The programs Windows is asked to trust. The bundled Java runtime is already signed by its publisher.
    & "$PSScriptRoot\scripts\sign-files.ps1" -Path (Join-Path $image 'Fish.exe'),(Join-Path $image 'app\fish-native.dll'),
        (Join-Path $image 'Install-Fish.ps1'),(Join-Path $image 'Uninstall-Fish.ps1')
    $source = Join-Path $image 'app\source'
    New-Item -ItemType Directory -Force $source | Out-Null
    Copy-Item src,scripts,tests $source -Recurse
    Copy-Item build.ps1,Setup-Fish.cmd,Setup-Fish.ps1,Install-Fish.ps1,Uninstall-Fish.ps1,Publish-FishUpdate.ps1,RELEASE-NOTES.md,tools.psd1,README.md,MANUAL.md,ADMIN.md,AI-CONFIG.md,CONFIG-SCHEMA.json,COMPATIBILITY.md,LICENSE,NOTICE,PRODUCT.md,DESIGN.md $source
    $coreSource = Join-Path $source 'vendor\tn5250j'
    New-Item -ItemType Directory -Force $coreSource | Out-Null
    Copy-Item vendor\tn5250j\src $coreSource -Recurse
    Copy-Item vendor\tn5250j\LICENSE $coreSource
    [IO.File]::WriteAllText((Join-Path $coreSource 'REVISION'), $pin + "`n", [Text.UTF8Encoding]::new($false))
    Compress-Archive -Path "$source\*" -DestinationPath (Join-Path $distribution 'Fish-source.zip') -Force
}
if ($Task -eq 'Run' -or $Task -eq 'Demo') {
    $appArgs = @()
    if ($Task -eq 'Demo') { $appArgs += '--demo' }
    & "$Jdk\bin\java.exe" -Xmx512m @fxJvmArgs -jar dist\Fish.jar @appArgs
    if ($LASTEXITCODE -ne 0) { throw 'Application exited with an error.' }
}
Write-Host "Fish $Task complete."
