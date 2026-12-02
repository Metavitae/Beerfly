---
title: "AR play area is where the player walked, not the floor the camera saw"
author: Metavitae
date: 2026-12-02
branch: main
cost: { minutes: 46, tokens: 685399 }
id: l-93df7a08
scope: repo
status: active
src: agent
touches:
  - app/build.gradle.kts
  - app/src/main/java/com/metavitae/beerfly/FlyGL.kt
  - app/src/main/java/com/metavitae/beerfly/MainActivity.kt
  - ".github/workflows/android.yml"
  - README.md
  - app/beerfly-debug.jks
  - app/src/main/AndroidManifest.xml
  - app/src/main/assets/music/LICENSES-sounds.md
  - app/src/main/assets/music/clap_1.ogg
  - app/src/main/assets/music/hat_1.ogg
---

## Decided
The flying area of a room-scan AR game is where the player walked during the scan plus about 1 m around it, never floor the camera saw at a distance.

## Tried and ruled out
A convex outline around all floor the phone saw: the founder's first round had the beerflies fly through the doorway into the next room (17 m² counted for one room), because floor seen through the door counted.

## Watch out
The walk is the fence: tell the player to walk all over the play space. Result after the fix: 5 s outside in 100 s, founder: "Much better. I'm actually having fun!"

In the code: app/src/main/java/com/metavitae/beerfly/FlyGL.kt, REACH_M, walkedZone, inside(), scanStep() floor filter.
