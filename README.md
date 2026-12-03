# Déchet AI

An Android app that tells you where your waste goes. Take a photo of an object: Gemini identifies it and its material, says whether it can be recycled and which bin it belongs in, and the map shows the nearest collection points in Geneva that accept that material.

## What it does

- **Photo analysis with Gemini** (`gemini-2.0-flash`): the app sends the photo with a prompt that asks for a strict JSON answer: object, main material, recyclable (yes / no / partly), destination bin and one practical tip.
- **Location-aware advice**: the phone's location is turned into a city name, which is added to the prompt so the sorting rules can match the place.
- **Collection points on a map**: the app loads Geneva's waste collection points from the SITG open data service (`GOL_DECHETTERIE`, GeoJSON) and shows them on Google Maps.
- **Filter by material**: after the analysis, the map keeps only the points that accept the detected material (glass, paper, PET, aluminium, batteries, textiles, bulky waste, scrap metal, organic waste) and zooms to you.

## Stack

Kotlin · Android Views with View Binding · Gemini API (Google AI client SDK) · Google Maps SDK · Play Services Location · OkHttp · kotlinx.serialization · SITG open data

## Run it

1. Open the project in Android Studio.
2. Copy `local.properties.example` to `local.properties` and fill in your SDK path, a Gemini API key and a Google Maps API key.
3. Run it on a phone with a camera and allow camera and location access.

The keys are read at build time from `local.properties`, which is ignored by git.

## Context

Group project for the Séminaire de programmation, University of Geneva, 2025.
Built by Théo Gaillard and Alessandro Caldara.

## License

All rights reserved. This code is shared for viewing only: it may not be used, copied, modified or distributed without the authors' written permission. See [LICENSE](LICENSE).
