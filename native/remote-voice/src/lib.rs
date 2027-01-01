// SPDX-License-Identifier: LGPL-2.1-or-later
//! One stateful receiver per audio worker. No native address ever crosses into Java.
use remotehub_codec_g7221::Decoder;
use std::cell::RefCell;

thread_local! {
    static RECEIVER: RefCell<Option<Decoder>> = const { RefCell::new(None) };
}

#[unsafe(no_mangle)]
pub extern "C" fn e900_reset() {
    RECEIVER.with(|slot| *slot.borrow_mut() = None);
}

// The JNI adapter passes two distinct fixed-size stack arrays, after checking
// their exact lengths. Return 0 for loss concealment, -1 for a decoding error.
#[unsafe(no_mangle)]
pub extern "C" fn e900_decode(frame: &[u8; 40], output: &mut [i16; 320]) -> i32 {
    RECEIVER.with(|slot| {
        let mut state = slot.borrow_mut();
        let decoder = state.get_or_insert_with(Decoder::new);
        let previous = decoder.concealed;
        match decoder.decode_samples(frame) {
            Ok(samples) => {
                *output = samples;
                i32::from(decoder.concealed == previous)
            }
            Err(_) => -1,
        }
    })
}
