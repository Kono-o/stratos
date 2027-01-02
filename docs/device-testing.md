# Playback validation

Use a debug build with the matching test server and disposable accounts. Record the device model, Android version, audio route, receiver firmware, network type, app revision and observed result. Use test audio you control.

## Track boundaries

The Android 14 emulator advanced through silent WAV files using the car media browser. The test sampled the media session every 50 ms and saw no buffering state during the first transition. The second position estimate was about 203 ms early relative to the first track’s nominal end. Media-session timestamps do not establish audio sample continuity.

For a digital loopback check, run these commands from the repository root.

```sh
python3 -B tools/test_transition.py
python3 tools/check_transition.py --generate /tmp/stratos-gap-test
```

1. Import both files and queue 01 before 02. Disable crossfade, silence skipping, normalization, EQ and other processing. Use normal speed and a lossless digital capture route at unity gain.
2. Capture one transition as 48 kHz stereo signed 16-bit PCM WAV. Keep the capture under a minute. Each six-second file has a short low-level noise marker next to the boundary.
3. Run `python3 tools/check_transition.py --measure capture.wav`. Zero extra frames means the markers touched exactly. A positive value counts inserted frames. Missing, repeated, reordered or modified markers invalidate the measurement. A resampled, microphone or Bluetooth recording cannot establish an exact result with this method.
4. Repeat with the screen off and after a seek. Record each route separately. A passing WAV test does not establish behavior for compressed sources or changing sample rates.

## Android Auto

Use a parked test setup. Verify cold launch, permission denial, voice search, offline browsing, transport controls, a disconnect during playback and reconnect. Check the first song and queue after each action. Verify incognito hides recent history.

## Network receivers

- On a trusted network, deny local network access, then grant it. Confirm discovery remains user initiated. Select a DLNA renderer and test play, pause, resume and stop with a saved file. Verify a second host cannot read the stream.
- Cast a saved queue containing a repeated imported track. Confirm the original queue index and position transfer. Check skip, previous, stop, network loss and switching to incognito.
- With permitted online test content, start at a nonzero queue index. Confirm the next stream is appended once, local entries are skipped and changing receivers ends the original sender. Record receiver errors without logging stream URLs.

## Listening parties and shared data

Use two accounts on separate phones. Verify late join, pause, host transfer, reconnect, process restart, revocation and changes during offline edits. Compare output using simultaneous recordings of the same marker on both devices. Report the observed offset across multiple transitions. Server timestamps alone cannot prove simultaneous output.

Follow a shared rule and sync after another editor changes it. Edit the private copy’s rules and verify later room revisions leave it alone. Test a withdrawn Taste DNA snapshot and a stale device attempting to upload history after account history deletion.
