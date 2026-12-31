#!/usr/bin/env bash
set -eu
cd "$(dirname "$0")"
mkdir -p build/tests
javac -encoding UTF-8 -d build/tests app/src/main/java/dev/contakex/{CastStats,CaptureSample,CastQueue,Wire,StreamSpec,UpdateFeed,InputPump,Retention,VideoFlow,Approval,MutualTls}.java tests/{WireTest,TrustTest,FlowTest,StreamTest,CastTest}.java
java -cp build/tests dev.contakex.WireTest
java -cp build/tests dev.contakex.FlowTest
java -cp build/tests dev.contakex.StreamTest
java -cp build/tests dev.contakex.CastTest
store=$(mktemp -d build/tests/keys.XXXXXXXX)
for role in viewer host; do
    keytool -genkeypair -keyalg EC -groupname secp256r1 -alias test -storepass test-only \
        -storetype PKCS12 -validity 2 -keystore "$store/$role.p12" -dname "CN=$role"
done
java -cp build/tests dev.contakex.TrustTest "$store/host.p12" "$store/viewer.p12"
