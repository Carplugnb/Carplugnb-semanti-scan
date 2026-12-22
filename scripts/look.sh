#!/usr/bin/env bash
# 에뮬레이터 없이 화면을 그려 봐요. 사용법: scripts/look.sh 목록파일   (목록: 이름 p|t|l 화면 [초], 결과: app/build/look/*.png)
set -e
gradle ${GRADLE_ARGS:-} :app:testDebugUnitTest --tests dev.semanti.scan.LookTest -Pshots=true -Plook="$(realpath "$1")" -q 2>&1 | grep -vE "^WARNING|^Picked up" || true
ls app/build/look
