package com.studiosubtitle.qa;

import java.io.File;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.charset.StandardCharsets;

public final class ClassicCt2Spike {
    private static native String nativeGenerate(String path, float[] mel, int[] tokens);

    private static native byte[] nativePcmFirstCue(String path, float[] pcm);

    public static void main(String[] args) throws Exception {
        File root = new File(args[0]);
        System.load(new File(root, "libc++_shared.so").getAbsolutePath());
        System.load(new File(root, "libstudio-classic-ct2-spike.so").getAbsolutePath());
        byte[] raw = Files.readAllBytes(new File(root, "mel.f32").toPath());
        if (raw.length != 960000) throw new AssertionError("Bad fixture size");
        float[] mel = new float[240000];
        ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer().get(mel);
        int[] prompt = {50258, 50266, 50359};
        String model = new File(root, "model").getAbsolutePath();
        String[] expected = new String(Files.readAllBytes(new File(root, "expected.txt").toPath()),
            java.nio.charset.StandardCharsets.US_ASCII).trim().split("\\R");
        for (int i = 0; i < 2; i++) {
            String[] result = nativeGenerate(model, mel, prompt).trim().split("\\R");
            if (!result[0].trim().equals(expected[0])) throw new AssertionError("Token IDs diverged");
            String[] wanted = expected[1].split(" ");
            String[] got = result[1].trim().split(" ");
            for (int v = 0; v < 2; v++) {
                float value = Float.parseFloat(got[v]);
                if (!Float.isFinite(value) || Math.abs(value - Float.parseFloat(wanted[v])) > 5e-4f) {
                    throw new AssertionError("Score or no-speech probability diverged");
                }
            }
        }
        try {
            nativeGenerate(model, new float[2], prompt);
            throw new AssertionError("Malformed mel accepted");
        } catch (IllegalStateException expectedError) {
            if (!expectedError.getMessage().contains("invalid spike arguments")) throw expectedError;
        }

        byte[] pcmBytes = Files.readAllBytes(new File(root, "neutral-ja.f32").toPath());
        if (pcmBytes.length == 0 || pcmBytes.length > 1920000 || pcmBytes.length % 4 != 0) {
            throw new AssertionError("Bad PCM fixture");
        }
        float[] pcm = new float[pcmBytes.length / 4];
        ByteBuffer.wrap(pcmBytes).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer().get(pcm);
        String response = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(nativePcmFirstCue(model, pcm))).toString();
        String first = "0\t5520\tおうこの場合会場のギャップやコースに似合くすることで、\n";
        if (!response.equals(first)) throw new AssertionError("Measured Japanese cue or unfinished-tail handling diverged");
        try {
            nativePcmFirstCue(model, new float[]{Float.NaN});
            throw new AssertionError("NaN PCM accepted");
        } catch (IllegalStateException expectedError) {
            if (!expectedError.getMessage().contains("finite normalized PCM")) throw expectedError;
        }
        try {
            nativePcmFirstCue(model, new float[480001]);
            throw new AssertionError("Oversized PCM accepted");
        } catch (IllegalStateException expectedError) {
            if (!expectedError.getMessage().contains("invalid PCM arguments")) throw expectedError;
        }
        System.out.println("CT2_X86_64_ANDROID_PCM_JA_CUE_PASS");
        System.out.println("CT2_X86_64_ANDROID_ART_PASS");
    }

    private ClassicCt2Spike() {}
}
