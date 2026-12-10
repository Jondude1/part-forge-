# PartForge

A 3D modeling app for Android tablets, with an AI coach that teaches you to model parts yourself,
can model them for you when you ask, and turns photos and measurements into parts for an
Anycubic Kobra S1.

## What's inside

- **The modeler:** [SolidCraft](https://github.com/tangency-labs/solidcraft) 0.58.0, a full
  parametric CAD engine (sketches, constraints, extrude, revolve, fillet, shell, holes, parameters,
  STEP/STL/3MF). PartForge downloads it once (about 98 MB, checked against a fixed SHA-256) and runs
  it offline in a WebView.
- **Coach:** a side panel that can read the live design. *Teach me* explains one step at a time and
  checks your work without touching the model. *Show me* does one step and explains it. *Do it*
  builds the part, with one tap to undo everything it changed.
- **Learn:** ten short lessons, from moving the view to a capstone part of your own, each step
  checked against the design.
- **Measure:** take a photo with a credit card or a sheet of paper flat beside the object, drag the
  handles onto its corners, then tap to measure lengths and holes in real millimeters. Add caliper
  readings and send it all to the coach.
- **Export for Kobra S1:** checks the part fits the 250 mm bed and hands a 3MF or STL to Anycubic
  Slicer Next, Share, or Downloads.

## Brain

The coach asks Nexus ATLAS (`/atlas/ask-claude`) first and the Claude API second, or the other way
round in Settings. Photos always go to Claude, since only Claude can look at them.

## Builds

Every push to `main` runs the unit tests and lint, builds a release APK signed with the permanent
key in `keystore/`, and publishes it as a GitHub Release. The app checks the latest release and
updates itself.

## Credits and licenses

SolidCraft is by Tangency Labs and is used under its MIT and Apache 2.0 licenses. Its name and logo
are reserved by its authors, so this app has its own name. PartForge is not made or endorsed by the
SolidCraft project.
