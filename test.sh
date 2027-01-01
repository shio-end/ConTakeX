#!/usr/bin/env bash
set -eu
cd "$(dirname "$0")"
mkdir -p build/tests
javac -encoding UTF-8 -d build/tests app/src/main/java/dev/contakex/{StreamRecovery,FramePacer,GameAudio,PadFrame,LiveAudio,CastStats,CaptureSample,CastQueue,Wire,StreamSpec,UpdateFeed,InputPump,Retention,VideoFlow,Approval,MutualTls}.java tests/{WireTest,TrustTest,FlowTest,StreamTest,CastTest,LiveAudioTest,GameTest,SpeedTest,RecoveryTest}.java
java -cp build/tests dev.contakex.WireTest
java -cp build/tests dev.contakex.FlowTest
java -cp build/tests dev.contakex.StreamTest
java -cp build/tests dev.contakex.CastTest
java -cp build/tests dev.contakex.LiveAudioTest
java -cp build/tests dev.contakex.GameTest
java -cp build/tests dev.contakex.SpeedTest
java -cp build/tests dev.contakex.RecoveryTest
if command -v ffmpeg >/dev/null && ffmpeg -hide_banner -encoders 2>/dev/null | grep -q " libx264 "; then
    javac -encoding UTF-8 -cp build/tests -d build/tests tests/AvLoopback.java
    java -cp build/tests dev.contakex.AvLoopback
fi
store=$(mktemp -d build/tests/keys.XXXXXXXX)
for role in viewer host; do
    keytool -genkeypair -keyalg EC -groupname secp256r1 -alias test -storepass test-only \
        -storetype PKCS12 -validity 2 -keystore "$store/$role.p12" -dname "CN=$role"
done
java -cp build/tests dev.contakex.TrustTest "$store/host.p12" "$store/viewer.p12"
