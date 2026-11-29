package com.dukaansaathi.voice;

import java.util.List;

import org.springframework.stereotype.Component;

/**
 * Speech-to-text: Wispr Flow when its key is set (and the audio is WAV, which the microphone always sends), otherwise Gnani Prisma.
 * Text-to-speech stays with Gnani (GnaniClient.speak).
 */
@Component
public class SpeechToText {
    private final WisprClient wispr;
    private final GnaniClient gnani;

    public SpeechToText(WisprClient wispr, GnaniClient gnani) {
        this.wispr = wispr;
        this.gnani = gnani;
    }

    public boolean configured() {
        return wispr.configured() || gnani.configured();
    }

    /** Can this audio be heard at all? An mp3 upload needs Gnani, because Wispr only takes WAV. */
    public boolean canRead(String fileName) {
        return gnani.configured() || (wispr.configured() && wispr.canRead(fileName));
    }

    /** The name stored with a transcript and shown in the audit, so you can see which service heard it. */
    public String engineName(String fileName) {
        return usesWispr(fileName) ? "Wispr Flow" : "Gnani Prisma";
    }

    /** The name for the microphone, which always sends WAV. */
    public String engineName() {
        return engineName("speech.wav");
    }

    public String transcribe(byte[] audio, String fileName, List<String> boost, String language) {
        return usesWispr(fileName) ? wispr.transcribe(audio, boost, language) : gnani.transcribe(audio, fileName, boost, language);
    }

    private boolean usesWispr(String fileName) {
        return wispr.configured() && wispr.canRead(fileName);
    }
}
