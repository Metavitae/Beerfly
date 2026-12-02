---
title: "AR play area is where the player walked, not the floor the camera saw"
author: Metavitae
date: 2026-12-02
branch: main
cost: { minutes: 61, tokens: 849730 }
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
When the player leaves the app after the scan, the room must be scanned again (quick walk) before beerflies fly. The founder chose this over a printed coaster marker or standing on a remembered start spot.

## Tried and ruled out
A convex outline around all floor the phone saw: the founder's first round had the beerflies fly through the doorway into the next room (17 m² counted for one room), because floor seen through the door counted.
Keeping the old room pin across leaving the app: Android takes the camera, Google AR loses its map and restarts it from where the phone is when the app reopens, so the room lands around the player (founder: beerflies in another room, then in the patio).

## Watch out
The walk is the fence: tell the player to walk all over the play space. Result after the fix: 5 s outside in 100 s, founder: "Much better. I'm actually having fun!"

In the code: app/src/main/java/com/metavitae/beerfly/FlyGL.kt, REACH_M, walkedZone, inside(), scanStep() floor filter.
Any Kithe AR game with waits or surprise rounds (players switch apps) has this problem; one shared room needs a marker or cloud anchor later.

In the code: MainActivity.kt roomLost, rescan(fresh), launch(); FlyGL.kt startRoundAfterScan, resumeAfterScan ("scanround"/"scanresume").
