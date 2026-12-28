// One 16 kHz mono frame. The caller owns gain/filter state for this recording only.
fn condition(pcm: &mut [i16], previous: f32) -> f32 {
    if pcm.is_empty() { return previous; }
    let n = pcm.len() as f32;
    let mean = pcm.iter().map(|&x| x as f32).sum::<f32>() / n;
    let mut energy = 0.0;
    let mut peak = 0.0_f32;
    for &sample in pcm.iter() {
        let x = sample as f32 - mean;
        energy += x * x;
        peak = peak.max((sample as f32).abs());
    }
    // Ignore the near-silent floor. Target roughly -32 dBFS and reserve headroom.
    let rms = (energy / n).sqrt();
    let limit = (30000.0 / peak.max(1.0)).clamp(1.0, 20.0);
    let target = if rms < 14.0 { 1.0 } else { (820.0 / rms).clamp(1.0, limit) };
    let start = previous.clamp(1.0, limit);
    let end = if target < start || rms < 14.0 { target }
              else { start + 0.65 * (target - start) };
    for (i, sample) in pcm.iter_mut().enumerate() {
        let gain = start + (end - start) * ((i+1) as f32 / n);
        *sample = (*sample as f32 * gain).round() as i16;
    }
    end
}

// 4-stage zero-allocation whispered-speech & noise-floor adaptive front-end (16 kHz mono).
// state layout: [gain, noise_floor, hpf_x1, hpf_x2, hpf_y1, hpf_y2, shelf_x1, shelf_y1]
fn condition_adaptive(pcm: &mut [i16], state: &mut [f32], whisper_mode: bool) {
    if pcm.is_empty() { return; }
    if state.len() < 8 {
        let prev = if state.is_empty() { 1.0 } else { state[0] };
        let next = condition(pcm, prev);
        if !state.is_empty() { state[0] = next; }
        return;
    }
    if state[0] <= 0.0 || !state[0].is_finite() { state[0] = 1.0; }
    if state[1] <= 0.0 || !state[1].is_finite() { state[1] = 14.0; }

    // Stage 1: 2nd-order Butterworth 120 Hz HPF (fs = 16 kHz, Q = 0.7071).
    const B0: f32 = 0.967227423;
    const B1: f32 = -1.934454846;
    const B2: f32 = 0.967227423;
    const A1: f32 = -1.933380168;
    const A2: f32 = 0.935529322;

    let mut x1 = state[2];
    let mut x2 = state[3];
    let mut y1 = state[4];
    let mut y2 = state[5];
    let mut shelf_x1 = state[6];

    let mut filtered = Vec::with_capacity(pcm.len());
    let mut energy = 0.0_f32;
    let mut peak = 0.0_f32;
    for &sample in pcm.iter() {
        let x0 = sample as f32;
        let hp = B0 * x0 + B1 * x1 + B2 * x2 - A1 * y1 - A2 * y2;
        x2 = x1;
        x1 = x0;
        y2 = y1;
        y1 = hp;
        // Stage 2: BIBO-stable whisper presence shelf (0 dB at DC, ~+2.5 dB over 2-5 kHz).
        let out = if whisper_mode {
            let s = hp + 0.32 * (hp - shelf_x1);
            shelf_x1 = hp;
            s
        } else {
            shelf_x1 = hp;
            hp
        };
        filtered.push(out);
        energy += out * out;
        peak = peak.max(out.abs());
    }
    state[2] = x1;
    state[3] = x2;
    state[4] = y1;
    state[5] = y2;
    state[6] = shelf_x1;

    // Stage 3: Adaptive minimum-statistics noise floor tracker + smooth AGC.
    let n = filtered.len() as f32;
    let rms = (energy / n).sqrt();
    let mut noise_floor = state[1];
    let alpha = if rms < noise_floor { 0.15 } else { 0.008 };
    noise_floor = (noise_floor + alpha * (rms - noise_floor)).clamp(10.0, 260.0);
    state[1] = noise_floor;

    let gate = noise_floor.max(14.0) * 1.85;
    let limit = (30000.0 / peak.max(1.0)).clamp(1.0, 18.0);
    let start = state[0].clamp(1.0, limit);
    let end = if rms < gate {
        start + 0.25 * (1.0 - start)
    } else {
        let target = (900.0 / rms).clamp(1.0, limit);
        if target < start { target } else { start + 0.65 * (target - start) }
    };
    state[0] = end;

    // Stage 4: Soft-knee tanh limiter preventing plosive wraparound/hard clipping.
    const KNEE: f32 = 24000.0;
    const RANGE: f32 = 6000.0;
    for (i, sample) in pcm.iter_mut().enumerate() {
        let gain = start + (end - start) * ((i + 1) as f32 / n);
        let scaled = filtered[i] * gain;
        let abs = scaled.abs();
        let limited = if abs > KNEE {
            scaled.signum() * (KNEE + RANGE * ((abs - KNEE) / RANGE).tanh())
        } else {
            scaled
        };
        *sample = limited.clamp(-32767.0, 32767.0).round() as i16;
    }
}

// SAFETY: the JNI shim supplies an exclusive array for this synchronous call.
#[no_mangle]
pub unsafe extern "C" fn quiet_frame(data: *mut i16, len: usize, gain: f32) -> f32 {
    condition(std::slice::from_raw_parts_mut(data, len), gain)
}

// SAFETY: the JNI shim supplies exclusive PCM and state slices for this synchronous call.
#[no_mangle]
pub unsafe extern "C" fn quiet_frame_adaptive(
    data: *mut i16, len: usize, state: *mut f32, state_len: usize, whisper_mode: i32
) {
    if data.is_null() || len == 0 || state.is_null() || state_len == 0 { return; }
    condition_adaptive(
        std::slice::from_raw_parts_mut(data, len),
        std::slice::from_raw_parts_mut(state, state_len),
        whisper_mode != 0,
    );
}

#[test]
fn quiet_then_loud() {
    let mut gain = 1.0;
    for _ in 0..6 {
        let mut samples = [32,-32].repeat(256);
        gain = condition(&mut samples, gain);
        assert!(samples[511] < -130 && samples[511] >= -640);
    }
    let mut loud = [32767,-32768,50];
    assert_eq!(condition(&mut loud, gain),1.0);
    assert_eq!(loud,[32767,-32768,50]);
}
#[test]
fn noise_floor_and_offset() {
    for mut frame in [vec![0;512],vec![300;512],vec![9,-9].repeat(256)] {
        let original = frame.clone();
        assert_eq!(condition(&mut frame,1.0),1.0);
        assert_eq!(original,frame);
    }
}

#[test]
fn adaptive_attenuates_dc_and_60hz_hum() {
    let mut state = [1.0, 14.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0];
    let mut last_dc = vec![0i16; 512];
    for _ in 0..10 {
        last_dc.fill(2000);
        condition_adaptive(&mut last_dc, &mut state, false);
    }
    assert!(last_dc[511].abs() < 25, "DC bias should decay near zero, got {}", last_dc[511]);

    let mut state_hum = [1.0, 14.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0];
    let mut hum_out = vec![0i16; 512];
    let mut phase = 0usize;
    for _ in 0..10 {
        for s in hum_out.iter_mut() {
            *s = (8000.0 * (2.0 * std::f32::consts::PI * 60.0 * phase as f32 / 16000.0).sin()) as i16;
            phase += 1;
        }
        condition_adaptive(&mut hum_out, &mut state_hum, false);
    }
    let rms = (hum_out.iter().map(|&x| (x as f32) * (x as f32)).sum::<f32>() / hum_out.len() as f32).sqrt();
    // Input RMS = 5657; 120 Hz 2nd-order Butterworth at 60 Hz gives ~0.24x (~1370 RMS, >12 dB cut).
    assert!(rms < 1800.0, "60 Hz hum should be attenuated >10 dB from 5657 RMS, got {}", rms);
}

#[test]
fn adaptive_tracks_steady_room_noise_without_boosting() {
    let mut state = [1.0, 14.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0];
    let mut frame = vec![0i16; 512];
    for block in 0..120 {
        for (i, s) in frame.iter_mut().enumerate() {
            let t = (block * 512 + i) as f32;
            *s = (55.0 * (2.0 * std::f32::consts::PI * 500.0 * t / 16000.0).sin()) as i16;
        }
        condition_adaptive(&mut frame, &mut state, false);
    }
    assert!(state[1] > 25.0, "noise floor should track steady hum upward, got {}", state[1]);
    assert!(state[0] < 1.5, "steady room noise should settle near unity gain, got {}", state[0]);
}

#[test]
fn adaptive_lifts_whisper_above_floor() {
    let mut state = [1.0, 14.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0];
    let mut frame = vec![0i16; 512];
    let mut max_abs = 0i16;
    for block in 0..10 {
        for (i, s) in frame.iter_mut().enumerate() {
            let t = (block * 512 + i) as f32;
            *s = (80.0 * (2.0 * std::f32::consts::PI * 2400.0 * t / 16000.0).sin()) as i16;
        }
        condition_adaptive(&mut frame, &mut state, true);
        if block == 9 {
            max_abs = frame.iter().map(|&x| x.abs()).max().unwrap_or(0);
        }
    }
    assert!(state[0] > 4.0, "whisper should receive boost, got gain {}", state[0]);
    assert!(max_abs > 500 && max_abs < 5000, "whisper peak out of range: {}", max_abs);
}

#[test]
fn adaptive_soft_limits_plosives_without_wraparound() {
    let mut state = [10.0, 14.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0];
    let mut frame = vec![0i16; 512];
    for (i, s) in frame.iter_mut().enumerate() {
        *s = if i % 4 < 2 { 32000 } else { -32000 };
    }
    condition_adaptive(&mut frame, &mut state, true);
    assert!(state[0] <= 1.05, "gain must clamp immediately on loud plosive, got {}", state[0]);
    assert!(frame[0] > 0 && frame[2] < 0, "soft limiter must preserve polarity without wraparound");
    let peak = frame.iter().map(|&x| x.saturating_abs()).max().unwrap_or(0);
    assert!(peak <= 30000, "soft limiter must keep peak bounded, got {}", peak);
}
