#!/usr/bin/env bash
# Shared by the GitHub preview and release runners. The tests never need signing material.
set -euo pipefail
mkdir -p work/classes
curl -fsSL --retry 4 -o work/json.jar https://repo.maven.apache.org/maven2/org/json/json/20240303/json-20240303.jar
echo '3cf6cd6892e32e2b4c1c39e0f52f5248a2f5b37646fdfbb79a66b46b618414ed  work/json.jar' | sha256sum -c -

python -m unittest discover -s scripts -p 'test_*.py' -v
src=app/src/main/java/com/e900v22f/suite
javac --release 8 -encoding UTF-8 -cp work/json.jar -d work/classes "$src"/{VoiceCommand,VoiceFacts,VoiceWeights,VoiceKnowledge,VoiceNetwork,VoiceAppMatch,VoiceText,Dictation,FirmwareIdentity,RemoteFrames,RemoteProfile,VoiceSignal,OtaPreflight,UpdateManifest,UpdateTransfer}.java tests/*.java
for test in VoiceCommandTest VoiceFactsTest VoiceTextTest FirmwareIdentityTest RemoteVoiceTest UpdateTransferTest; do
  java -cp work/classes:work/json.jar "com.e900v22f.suite.$test"
done
