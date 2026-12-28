package com.e900v22f.tests;

import android.os.RecoverySystem;
import java.io.File;

/** Runs Android's own whole-file signer and VINTF checks on a local fixture. No install or reboot. */
public final class VerifyOta {
    public static void main(String[] args) throws Exception {
        if (args.length != 2) throw new IllegalArgumentException("Expected OTA.zip and otacerts.zip");
        RecoverySystem.verifyPackage(new File(args[0]), progress -> {
            if (progress % 10 == 0) System.out.println("Android verifier " + progress + "%");
        }, new File(args[1]));
        System.out.println("Android verified the OTA signature and VINTF compatibility");
    }
}
