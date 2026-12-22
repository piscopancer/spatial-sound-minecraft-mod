param([ValidateSet("Both","Spatial","Far","SPR")][string]$Mode="Both",[switch]$SkipSpatialBuild,[switch]$PrepareOnly)
$ErrorActionPreference="Stop"
$far="C:\dev\minecraft\Far Sound"
$studio="$far\run-studio"
$base="$far\run-local"
$env:PATH="$env:JAVA_HOME\bin;$env:PATH"
Set-Location $PSScriptRoot
$spatial=$Mode -in 'Both','Spatial'
if($spatial -and !$SkipSpatialBuild){ & ./run-local.ps1 -BuildOnly }
if($Mode -ne 'Spatial'){
    Push-Location $far
    try { & ./run-local.ps1 -BuildOnly } finally { Pop-Location }
}
if(!(Test-Path "$studio/config")){
    New-Item -ItemType Directory -Force $studio | Out-Null
    Copy-Item "$base/config" "$studio/config" -Recurse
    if(Test-Path "$base/options.txt"){Copy-Item "$base/options.txt" $studio}
}
if(!$PrepareOnly -and !(Test-Path "$studio/saves")){
    # Make a private test snapshot once. Do not copy a world with an active session.
    $stage="$studio/snapshot-"+[guid]::NewGuid()
    New-Item -ItemType Directory $stage | Out-Null
    foreach($world in Get-ChildItem "$base/saves" -Directory){
        $session=$null
        try{
            $file=Join-Path $world.FullName 'session.lock'
            if(Test-Path $file){$session=[IO.File]::Open($file,'Open','Read','None')}
            $dest=New-Item -ItemType Directory (Join-Path $stage $world.Name)
            Get-ChildItem -LiteralPath $world.FullName -Exclude 'session.lock' | Copy-Item -Destination $dest.FullName -Recurse
        }finally{if($session){$session.Dispose()}}
    }
    Rename-Item -LiteralPath $stage -NewName saves
}
$lock=[IO.File]::Open("$studio/studio.lock",'OpenOrCreate','ReadWrite','None')
try{
    $mods="$studio/mods"
    New-Item -ItemType Directory -Force $mods | Out-Null
    foreach($name in 'spr.jar','studio-far.jar','studio-spatial.jar'){
        if(Test-Path "$mods/$name"){Move-Item -LiteralPath "$mods/$name" -Destination "$studio/$name.disabled" -Force}
    }
    Copy-Item "$base/mods/yet_another_config_lib_v3-3.8.2+1.21.1-neoforge.jar" $mods -Force
    if($Mode -ne 'Spatial'){Copy-Item "$far/build/dev-next.jar" "$mods/studio-far.jar"}
    if($Mode -eq 'SPR'){Copy-Item "$base/mods/spr.jar" $mods}
    if($spatial){
        $jar=if($Mode -eq 'Spatial'){'build/dev-next.jar'}else{'build/libs/spatial-sound-1.21.1-0.1.0.jar'}
        Copy-Item $jar "$mods/studio-spatial.jar"
    }
    Get-ChildItem $mods -Name
    if(!$PrepareOnly){
        $argsFile=if($Mode -eq 'Spatial'){"$PSScriptRoot/build/local/launch.args"}else{"$far/build/local/launch.args"}
        Set-Location $studio
        java "@$argsFile"
        if($LASTEXITCODE){throw 'Minecraft failed'}
    }
}finally{$lock.Dispose()}


