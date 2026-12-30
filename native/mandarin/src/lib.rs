//! Local speech for a single foreground answer. Only the dedicated speech worker calls JNI.
use chibi_tts::model::{Model, Options};
use std::cell::OnceCell;
use zh_frontend::{ZhFrontend, symbols::symbol_id};

thread_local! {
    static READER: OnceCell<ZhFrontend> = const { OnceCell::new() };
}

fn speak(weights: &[u8], text: &str) -> Result<Vec<i16>, String> {
    let file = chibi_core::gguf::read(weights)?;
    let model = Model::new(&file)?;
    if model.config.sample_rate != 24_000.0 || text.chars().count() > 92 {
        return Err("invalid sentence or rate".into());
    }
    let options = Options { voice: 0, speed: 1.04, pitch_shift: 0.0, pitch_range: 1.0, seed: 29 };
    let mut audio = Vec::new();
    let sentences = READER.with(|slot| slot.get_or_init(ZhFrontend::new).frontend_sentences(text, 38));
    for sentence in sentences {
        let ids = sentence.symbols.iter().map(|sym| symbol_id(sym).map(usize::from))
            .collect::<Option<Vec<_>>>().ok_or("unsupported symbol")?;
        if ids.is_empty() || ids.len() > 200 || ids.len() != sentence.tones.len() {
            return Err("unsupported sentence".into());
        }
        let tones: Vec<_> = sentence.tones.into_iter().map(usize::from).collect();
        let wave = model.synthesize::<String>(&ids, &tones, &options, None, None, |frames| {
            if frames.iter().sum::<usize>() > 1600 { Err("sentence too long".into()) } else { Ok(frames) }
        })?;
        if wave.audio.len() + audio.len() > 24_000 * 30 { return Err("audio too long".into()); }
        audio.extend(wave.audio.into_iter().map(|v| (v.clamp(-1.0, 1.0) * 32767.0) as i16));
        audio.resize(audio.len() + 3600, 0);
    }
    Ok(audio)
}

// SAFETY: the adapter supplies aligned, disjoint buffers with these lengths for the call only.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn e900_speak(model: *const u8, size: usize, utf8: *const u8, len: usize,
                                    output: *mut i16, capacity: usize) -> i32 {
    std::panic::catch_unwind(|| {
        let bytes = unsafe { std::slice::from_raw_parts(model, size) };
        let input = unsafe { std::slice::from_raw_parts(utf8, len) };
        let Ok(text) = std::str::from_utf8(input) else { return -1; };
        let Ok(pcm) = speak(bytes, text) else { return -1; };
        if pcm.is_empty() || pcm.len() > capacity { return -1; }
        unsafe { std::ptr::copy_nonoverlapping(pcm.as_ptr(), output, pcm.len()) };
        pcm.len() as i32
    }).unwrap_or(-1)
}

#[test]
fn audible_mandarin() {
    let model = std::fs::read(std::env::var("E900_SPEAKER").unwrap()).unwrap();
    for text in ["今天钦州晴，气温二十二度。", "为你播报最新新闻。"] {
        let pcm = speak(&model, text).unwrap();
        assert!(pcm.len() > 24_000 && pcm.iter().filter(|v| v.unsigned_abs() > 200).count() > 2000);
    }
}
