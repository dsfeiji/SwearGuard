package com.example.swearguard;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

public final class PcmAudioUtil {
    private PcmAudioUtil() {
    }

    public static short[] downsample48kTo16k(short[] input) {
        if (input.length < 3) {
            return input;
        }

        int outputLength = input.length / 3;
        short[] output = new short[outputLength];
        for (int i = 0; i < outputLength; i++) {
            int baseIndex = i * 3;
            int mixed = input[baseIndex] + input[baseIndex + 1] + input[baseIndex + 2];
            output[i] = (short) (mixed / 3);
        }
        return output;
    }

    public static byte[] shortsToLittleEndianBytes(short[] samples) {
        ByteBuffer buffer = ByteBuffer.allocate(samples.length * Short.BYTES).order(ByteOrder.LITTLE_ENDIAN);
        for (short sample : samples) {
            buffer.putShort(sample);
        }
        return buffer.array();
    }
}
