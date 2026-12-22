$ErrorActionPreference='Stop'
Set-Location "$PSScriptRoot/.."
$env:PATH="$env:JAVA_HOME/bin;$env:PATH"
$dir='build/verify'
New-Item -ItemType Directory -Force "$dir/META-INF/services" | Out-Null
'MixinCheck' | Set-Content -Encoding ascii "$dir/META-INF/services/org.spongepowered.asm.service.IMixinService"
'MixinCheck$Properties' | Set-Content -Encoding ascii "$dir/META-INF/services/org.spongepowered.asm.service.IGlobalPropertyService"
$libs=((Get-Content build/local/compiler.args)[6]).Trim('"').Split(';') | Where-Object {$_ -notmatch 'modlauncher-|securejarhandler-|bootstraplauncher-'}
$cp=(@($dir,'build/libs/spatial-sound-1.21.1-0.1.0.jar')+$libs) -join ';'
@('-proc:none','-cp',('"'+$cp+'"'),'-d',$dir,'dev/tests/MixinCheck.java') | Set-Content -Encoding ascii "$dir/javac.args"
javac '@build/verify/javac.args'
if($LASTEXITCODE){throw 'Compile failed'}
foreach($mode in 'solo','both'){
    $testcp=$cp
    if($mode -eq 'both'){$testcp+=';C:/dev/minecraft/Far Sound/build/libs/far-sound-1.21.1-0.1.0.jar'}
    @('-cp',('"'+$testcp+'"'),'MixinCheck',$mode) | Set-Content -Encoding ascii "$dir/java.args"
    java '@build/verify/java.args'
    if($LASTEXITCODE){throw "Check failed: $mode"}
}
@('-proc:none','-cp',('"'+$cp+'"'),'-d',$dir,'dev/tests/RoomCheck.java') | Set-Content -Encoding ascii "$dir/javac.args"
javac '@build/verify/javac.args'
if($LASTEXITCODE){throw 'Audio test compilation failed'}
foreach($test in 'RoomCheck'){
    @( ('"-Djava.io.tmpdir='+$PWD.Path.Replace('\','/')+'/build/local"'),'-cp',('"'+$cp+'"'),$test) | Set-Content -Encoding ascii "$dir/java.args"
    java '@build/verify/java.args'
    if($LASTEXITCODE){throw "Check failed: $test"}
}


