package com.e900v22f.suite;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;

final class VoiceWeightsTest {
    public static void main(String[] args) throws Exception {
        File target = new File("work/verified.gguf");
        File part = new File("work/verified.part");
        if (args.length == 1) {
            try (FileInputStream source = new FileInputStream(args[0]); FileOutputStream out = new FileOutputStream(part)) {
                byte[] prefix = new byte[65536];
                new java.io.DataInputStream(source).readFully(prefix);
                out.write(prefix);
            }
        }
        new VoiceWeights().install(true,part,target,(route,percent) -> {
            if (percent == 100) System.out.println(route);
        });
        if (part.exists() || target.length() != VoiceWeights.SIZE) throw new AssertionError("Invalid model");
    }
}
