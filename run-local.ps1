param([switch]$BuildOnly, [string]$World, [switch]$Preview, [switch]$NoHotSwap, [switch]$WithSoundPhysics)
$ErrorActionPreference='Stop'
Set-Location $PSScriptRoot
$env:PATH="$env:JAVA_HOME\bin;$env:PATH"
# Offline fallback for this PC. Requires the local Modrinth 21.1.215 libraries and matching MDG artifacts.
$meta="$HOME/AppData/Roaming/ModrinthApp/meta"
$libs="$meta/libraries"
$localPaths = if (Test-Path ./local.paths.psd1) { Import-PowerShellDataFile ./local.paths.psd1 } else { @{} }
$modDev = $localPaths.ModDev ?? 'C:/dev/minecraft/onigirings-1.21.1/build/moddev'
$profileName = $localPaths.Profile ?? 'Created In China'
$neo=(Resolve-Path "$modDev/artifacts/neoforge-21.1.215.jar").Path
$v="$meta/versions/1.21.1-21.1.215"; $j=Get-Content "$v/*.json" -Raw | ConvertFrom-Json
$paths=foreach($l in $j.libraries){$f="$libs/"+$l.downloads.artifact.path;if($l.include_in_classpath -ne $false -and $l.downloads.artifact.path -and (Test-Path $f) -and $f -notmatch 'natives-(linux|macos|windows-arm64|windows-x86)'){$f.Replace('\','/')}}
$paths=$paths | Select-Object -Unique
$mp=($j.arguments.jvm | Where-Object {$_ -is [string] -and $_.StartsWith('${library_directory}/cpw')}).Replace('${library_directory}',$libs.Replace('\','/')).Replace('${classpath_separator}',';')
$vm=@('-Xmx3G',"-Djava.io.tmpdir=$PWD/build/local","-DlibraryDirectory=$libs",'-p',$mp,'--add-modules','ALL-MODULE-PATH','--add-opens','java.base/java.util.jar=cpw.mods.securejarhandler','--add-opens','java.base/java.lang.invoke=cpw.mods.securejarhandler','--add-exports','java.base/sun.security.util=cpw.mods.securejarhandler','--add-exports','jdk.naming.dns/com.sun.jndi.dns=java.naming')
$names=Get-Content "$modDev/clientLegacyClasspath.txt" | ForEach-Object {Split-Path $_ -Leaf}
$legacy=@($paths | Where-Object {$names -contains (Split-Path $_ -Leaf)})+@($neo,$neo.Replace('.jar','-client-extra-aka-minecraft-resources.jar'))
New-Item -ItemType Directory -Force build/local | Out-Null
$legacy | Set-Content build/local/legacy.txt -Encoding ascii
$vm+=@("-DlegacyClassPath.file=$PWD/build/local/legacy.txt",'-DignoreList=mixinextras-neoforge-0.5.0.jar,client-extra,neoforge-', '-cp',(($paths+$legacy | Select-Object -Unique) -join ';'),$j.mainClass,'--launchTarget','forgeclientdev','--version','21.1.215','--assetIndex','17','--assetsDir',"$meta/assets",'--gameDir','.','--fml.fmlVersion','4.0.42','--fml.mcVersion','1.21.1','--fml.neoForgeVersion','21.1.215','--fml.neoFormVersion','20240808.144430','--username','Dev','--accessToken','0')
$vm | ForEach-Object {'"'+$_.Replace('\','/')+'"'} | Set-Content build/local/launch.args -Encoding ascii

$universal="$libs/net/neoforged/neoforge/21.1.215/neoforge-21.1.215-universal.jar"
Push-Location build/local
try {
    jar xf $universal META-INF/jarjar/mixinextras-neoforge-0.5.0.jar
    if($LASTEXITCODE){throw 'Missing MixinExtras'}
} finally { Pop-Location }
$yacl="$HOME/AppData/Roaming/ModrinthApp/profiles/$profileName/mods/yet_another_config_lib_v3-3.8.2+1.21.1-neoforge.jar"
if (!(Test-Path -LiteralPath $yacl)) { throw "Missing YACL at $yacl" }
$cp=(@($neo,$yacl,"build/local/META-INF/jarjar/mixinextras-neoforge-0.5.0.jar")+$paths) -join ';'
$classes="build/local/classes-"+[guid]::NewGuid()
@('-proc:none','-encoding','UTF-8','-d',$classes,'-cp',('"'+$cp.Replace('\','/')+'"')) | Set-Content build/local/compiler.args -Encoding ascii
javac '@build/local/compiler.args' @(Get-ChildItem src -Recurse -Filter *.java | Select-Object -ExpandProperty FullName)
if($LASTEXITCODE){exit 1}
$runDir = if ($Preview) { 'run-preview' } else { 'run-local' }
New-Item -ItemType Directory -Force "$runDir/mods",build/libs | Out-Null
jar cf build/libs/spatial-sound-1.21.1-0.1.0.jar -C $classes . -C src/main/resources .
if($LASTEXITCODE){throw 'Packaging failed'}

# Add the memory-only server transport to the local copy, never to the release jar.
javac '@build/local/compiler.args' @(Get-ChildItem dev/java -Recurse -Filter *.java | Select-Object -ExpandProperty FullName)
if($LASTEXITCODE){throw 'Dev transport compilation failed'}
$mixins = Get-Content src/main/resources/spatial_sound.mixins.json -Raw | ConvertFrom-Json
$mixins.mixins += 'LocalServerMixin'
$mixins | ConvertTo-Json | Set-Content "$classes/spatial_sound.mixins.json" -Encoding ascii

jar cf build/dev-next.jar -C $classes . -C src/main/resources assets -C src/main/resources META-INF
if($LASTEXITCODE){throw 'Dev packaging failed'}

if(!$BuildOnly){ & ./studio.ps1 -Mode Both -SkipSpatialBuild }
