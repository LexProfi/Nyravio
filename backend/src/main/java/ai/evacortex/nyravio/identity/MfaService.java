/*
 * Nyravio — Open-Source AI Workspace
 *
 * Copyright (c) 2026 Aleksandr Listopad.
 * Developed by EvaCortex Lab.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * You may not use this file except in compliance with the License.
 * You may obtain a copy of the License at:
 *
 *     https://www.apache.org/licenses/LICENSE-2.0
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package ai.evacortex.nyravio.identity;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import org.springframework.stereotype.Service;

/**
 * MFA enrollment and recovery code management.
 * TOTP secret encryption/decryption delegated to {@link TotpService}.
 */
@Service
public class MfaService {

    private static final int RECOVERY_CODE_COUNT = 8;
    private static final int RECOVERY_CODE_LENGTH = 10;
    private static final String CODE_CHARS = "abcdefghijklmnopqrstuvwxyz0123456789";

    private final TotpService totpService;
    private final UserRepository userRepository;
    private final MfaRecoveryCodeRepository recoveryCodeRepository;
    private final SecureRandom secureRandom = new SecureRandom();

    public MfaService(TotpService totpService, UserRepository userRepository,
                      MfaRecoveryCodeRepository recoveryCodeRepository) {
        this.totpService = totpService;
        this.userRepository = userRepository;
        this.recoveryCodeRepository = recoveryCodeRepository;
    }

    /**
     * Starts MFA enrollment: generates a TOTP secret and stores it encrypted
     * on the user record (MFA not yet enabled). Returns the plaintext secret
     * and otpauth URI for QR code display.
     */
    public MfaEnrollResponse startEnrollment(User user) {
        if (user.isMfaEnabled()) {
            throw new IllegalStateException("MFA is already enabled for this user");
        }
        String base32Secret = totpService.generateSecret();
        String encrypted = totpService.encrypt(base32Secret);
        user.setTotpSecret(encrypted);
        userRepository.save(user);

        String otpAuthUri = totpService.generateOtpAuthUri(base32Secret, user.getEmail());
        return new MfaEnrollResponse(base32Secret, otpAuthUri);
    }

    /**
     * Confirms MFA enrollment by verifying the first TOTP code.
     * On success, enables MFA and generates recovery codes.
     *
     * @return plaintext recovery codes (displayed once to the user)
     */
    public List<String> confirmEnrollment(User user, String totpCode) {
        if (user.isMfaEnabled()) {
            throw new IllegalStateException("MFA is already enabled for this user");
        }
        if (user.getTotpSecret() == null) {
            throw new IllegalStateException("MFA enrollment not started — call enroll first");
        }

        String base32Secret = totpService.decrypt(user.getTotpSecret());
        if (!totpService.verifyCode(base32Secret, totpCode)) {
            return null; // invalid code
        }

        user.setMfaEnabled(true);
        userRepository.save(user);

        return generateRecoveryCodes(user.getId());
    }

    /** Verifies a TOTP code for an MFA-enabled user. */
    public boolean verifyTotp(User user, String totpCode) {
        if (!user.isMfaEnabled() || user.getTotpSecret() == null) {
            return false;
        }
        String base32Secret = totpService.decrypt(user.getTotpSecret());
        return totpService.verifyCode(base32Secret, totpCode);
    }

    /**
     * Verifies and consumes a single-use recovery code.
     *
     * @return true if a matching code was found and consumed
     */
    public boolean verifyRecoveryCode(User user, String recoveryCode) {
        String normalized = recoveryCode.replace("-", "").toLowerCase();
        String hash = sha256(normalized);

        List<MfaRecoveryCode> codes = recoveryCodeRepository.findAllByUserId(user.getId());
        for (MfaRecoveryCode stored : codes) {
            if (MessageDigest.isEqual(
                    hash.getBytes(StandardCharsets.UTF_8),
                    stored.getCodeHash().getBytes(StandardCharsets.UTF_8))) {
                recoveryCodeRepository.delete(stored);
                return true;
            }
        }
        return false;
    }

    /**
     * Regenerates all recovery codes for a user.
     * Invalidates all previously issued codes.
     *
     * @return plaintext recovery codes (displayed once to the user)
     */
    public List<String> regenerateRecoveryCodes(User user) {
        if (!user.isMfaEnabled()) {
            throw new IllegalStateException("MFA is not enabled for this user");
        }
        recoveryCodeRepository.deleteAllByUserId(user.getId());
        return generateRecoveryCodes(user.getId());
    }

    private List<String> generateRecoveryCodes(String userId) {
        recoveryCodeRepository.deleteAllByUserId(userId);

        List<String> plaintextCodes = new ArrayList<>(RECOVERY_CODE_COUNT);
        for (int i = 0; i < RECOVERY_CODE_COUNT; i++) {
            String code = generateRandomCode();
            String hash = sha256(code);
            recoveryCodeRepository.save(new MfaRecoveryCode(userId, hash));
            // Format as xxxxx-xxxxx for display
            plaintextCodes.add(code.substring(0, 5) + "-" + code.substring(5));
        }
        return plaintextCodes;
    }

    private String generateRandomCode() {
        var sb = new StringBuilder(RECOVERY_CODE_LENGTH);
        for (int i = 0; i < RECOVERY_CODE_LENGTH; i++) {
            sb.append(CODE_CHARS.charAt(secureRandom.nextInt(CODE_CHARS.length())));
        }
        return sb.toString();
    }

    static String sha256(String input) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(input.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 not available", e);
        }
    }
}
