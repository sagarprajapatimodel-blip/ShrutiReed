# Shruti Reed — Android prototype v0.2

## Tuning modes
1. EQ Tuning: equal-tempered 12-tone octave.
2. All 1st Shruti: applies the app's first experimental ratio set, with Sa and Pa held fixed.
3. All 2nd Shruti: applies the app's second experimental ratio set, with Sa and Pa held fixed.
4. Manual Arrangement: each note can be assigned 1st, 2nd, or Custom; enter exact Hz values and save/load named profiles.

## Layout
12 chromatic harmonium positions relative to Sa:
Sa, Komal Re, Shuddh Re, Komal Ga, Shuddh Ga, Shuddh Ma, Tivra Ma, Pa, Komal Dha, Shuddh Dha, Komal Ni, Shuddh Ni.

## Sound
Additive reed-like synthesis generates the requested fundamental frequency directly with harmonic partials. This is not an EQ or pitch-shift effect.

## Important
The included first/second ratio tables are experimental starting examples, not a definitive universal 22-shruti mapping. Please replace them with your selected guru/theoretical ratios or measured values. Sa and Pa are locked in preset modes. Manual mode permits changing all 12 notes, including Pa, for personal experiments.

## Build
Open in Android Studio, sync Gradle, connect an Android device with USB debugging or use an emulator, then Run. This is source code, not a compiled APK.
