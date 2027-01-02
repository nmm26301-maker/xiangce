#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
test_dir=$(mktemp -d)
trap 'rm -rf "$test_dir"' EXIT
java com.sun.tools.javac.Main --release 8 -d "$test_dir" app/src/main/java/com/flipyear/album/{TexturePolicy,PhotoQuality,StyleModel,LargePng,FullPhotoPolicy,AutoPlan,QuickFinish,WidgetPolicy,MediaPolicy,AlbumArchive,MotionPhoto,PhotoBatch,OriginalBytes,PhotoRegionPlan,PreviewCache,EncryptedArchive}.java tests/large/StyleCheck.java tests/large/QualityCheck.java tests/large/LargeCheck.java tests/auto/PlanCheck.java tests/{WidgetPolicyTest,MediaPolicyTest,AlbumArchiveTest,MotionPhotoTest,OriginalBytesTest,PhotoRegionPlanTest,PreviewCacheTest,EncryptedArchiveTest}.java
java -cp "$test_dir" com.flipyear.album.PlanCheck
java -cp "$test_dir" com.flipyear.album.WidgetPolicyTest
java -cp "$test_dir" com.flipyear.album.MediaPolicyTest
java -Xmx256m -cp "$test_dir" com.flipyear.album.AlbumArchiveTest

java -Xmx128m -cp "$test_dir" com.flipyear.album.MotionPhotoTest

java -Xmx128m -cp "$test_dir" com.flipyear.album.OriginalBytesTest

java -cp "$test_dir" com.flipyear.album.PhotoRegionPlanTest

java -cp "$test_dir" com.flipyear.album.PreviewCacheTest
java -Xmx128m -cp "$test_dir" com.flipyear.album.EncryptedArchiveTest

java -Xmx64m -cp "$test_dir" com.flipyear.album.LargeCheck
java -Xmx64m -cp "$test_dir" com.flipyear.album.StyleCheck
java -Xmx64m -cp "$test_dir" com.flipyear.album.QualityCheck

java com.sun.tools.javac.Main --release 8 -d "$test_dir" app/src/main/java/com/flipyear/album/{RepairSpeedPolicy,LargePng}.java tests/speed/SpeedCheck.java
java -cp "$test_dir" com.flipyear.album.SpeedCheck
