package com.getpcpanel.util.version;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Runs against the committed {@code SndCtrl.dll}, which CI signs with the same SignPath certificate as the
 * installers, so it is a real Authenticode signature made with the pinned key.
 */
class AuthenticodeVerifierTest {
    private static final Path SIGNED = Path.of("src/main/resources/SndCtrl.dll");

    @TempDir Path dir;

    @Test
    void verifiesTheCommittedSignedDllAndItsKeyIsPinned() throws Exception {
        var signer = AuthenticodeVerifier.verify(SIGNED);
        assertTrue(signer.getSubjectX500Principal().getName().contains("PCPanel"), signer.getSubjectX500Principal().getName());
        // The key the project signs with must be one the updater accepts, or every update would be refused.
        assertTrue(UpdateSource.INSTALLER_SIGNING_KEYS.contains(AuthenticodeVerifier.publicKeySha256(signer)),
                "UpdateSource.INSTALLER_SIGNING_KEYS lacks the key SndCtrl.dll is signed with: " + AuthenticodeVerifier.publicKeySha256(signer));
    }

    @Test
    void theChecksumFieldIsOutsideTheHash() throws Exception {
        var bytes = signedBytes();
        var checksum = optionalHeader(bytes) + 64;
        bytes[checksum] ^= 0x55;
        AuthenticodeVerifier.verify(write(bytes));
    }

    @Test
    void refusesAChangedByte() throws Exception {
        var bytes = signedBytes();
        bytes[0x400] ^= 0x01; // inside the first section
        assertRefused(bytes, "changed after it was signed");
    }

    @Test
    void refusesAChangedHeaderByte() throws Exception {
        var bytes = signedBytes();
        bytes[optionalHeader(bytes) + 4] ^= 0x01; // SizeOfCode, hashed like the rest of the header
        assertRefused(bytes, "changed after it was signed");
    }

    @Test
    void refusesBytesAfterTheSignature() throws Exception {
        var bytes = Arrays.copyOf(signedBytes(), signedBytes().length + 8);
        assertRefused(bytes, "not at the end of the file");
    }

    /** signtool counts the zeros that align the entry to eight bytes in its length (seen in real installers). */
    @Test
    void acceptsAlignmentZerosInTheEntryButNothingElse() throws Exception {
        var padded = withSignaturePadding(new byte[] { 0, 0, 0, 0, 0, 0, 0 });
        AuthenticodeVerifier.verify(write(padded));
        assertRefused(withSignaturePadding(new byte[] { 0, 0, 0, 1, 0, 0, 0 }), "trailing data");
        assertRefused(withSignaturePadding(new byte[] { 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0 }), "trailing data");
    }

    @Test
    void refusesAnUnsignedFile() throws Exception {
        var bytes = signedBytes();
        var entry = certificateEntry(bytes);
        var tableOffset = (int) u32(bytes, entry);
        Arrays.fill(bytes, entry, entry + 8, (byte) 0);
        assertRefused(Arrays.copyOf(bytes, tableOffset), "not signed");
    }

    @Test
    void refusesAFlippedSignatureByte() throws Exception {
        var bytes = signedBytes();
        var signature = signatureValueOffset(bytes);
        bytes[signature + 10] ^= 0x01;
        assertRefused(bytes, "does not verify");
    }

    @Test
    void refusesATamperedSignedDigest() throws Exception {
        var bytes = signedBytes();
        // The PE digest inside SpcIndirectDataContent: covered by the signed messageDigest attribute.
        var digest = indexOf(bytes, sha256OfPeHashPrefix(), certificateTableOffset(bytes));
        bytes[digest + 20] ^= 0x01;
        assertRefused(bytes, "does not match its digest");
    }

    /** Every single-bit change inside the signature either still verifies (the unsigned timestamp) or is refused cleanly. */
    @Test
    void neverFailsOtherwiseOnACorruptedSignature() throws Exception {
        var original = signedBytes();
        var tableOffset = certificateTableOffset(original);
        for (var i = tableOffset; i < original.length; i += 3) {
            var bytes = original.clone();
            bytes[i] ^= (byte) (1 << (i % 8));
            var file = write(bytes);
            try {
                AuthenticodeVerifier.verify(file);
            } catch (AuthenticodeVerifier.InvalidSignatureException expected) {
                // refused cleanly
            } catch (Exception e) {
                fail("Byte " + i + " made verification fail with " + e, e);
            }
        }
    }

    @Test
    void checkInstallerAcceptsAPinnedSignatureWithMatchingDigest() throws Exception {
        var file = write(signedBytes());
        var subject = WindowsInstallerUpdater.checkInstaller(file, "sha256:" + sha256(signedBytes()), UpdateSource.INSTALLER_SIGNING_KEYS);
        assertTrue(subject.contains("PCPanel"), subject);
        // GitHub may report no digest; the signature alone decides then.
        WindowsInstallerUpdater.checkInstaller(file, null, UpdateSource.INSTALLER_SIGNING_KEYS);
    }

    @Test
    void checkInstallerRefusesADigestMismatch() throws Exception {
        var file = write(signedBytes());
        var e = assertThrows(AutoUpdateService.UpdateException.class,
                () -> WindowsInstallerUpdater.checkInstaller(file, "sha256:" + "0".repeat(64), UpdateSource.INSTALLER_SIGNING_KEYS));
        assertTrue(e.getMessage().contains("does not match the release"), e.getMessage());
    }

    @Test
    void checkInstallerRefusesAValidSignatureFromAnotherKey() throws Exception {
        var file = write(signedBytes());
        var e = assertThrows(AutoUpdateService.UpdateException.class,
                () -> WindowsInstallerUpdater.checkInstaller(file, null, Set.of("0".repeat(64))));
        assertTrue(e.getMessage().contains("not signed by PCPanel"), e.getMessage());
    }

    @Test
    void checkInstallerRefusesATamperedFile() throws Exception {
        var bytes = signedBytes();
        bytes[0x400] ^= 0x01;
        var file = write(bytes);
        // The digest matches the tampered file, as it would when the release asset itself was replaced.
        var e = assertThrows(AutoUpdateService.UpdateException.class,
                () -> WindowsInstallerUpdater.checkInstaller(file, "sha256:" + sha256(bytes), UpdateSource.INSTALLER_SIGNING_KEYS));
        assertTrue(e.getMessage().contains("not validly signed"), e.getMessage());
    }

    @Test
    void findInstallerAssetReadsTheDigest() throws Exception {
        var releases = new ObjectMapper().readTree("""
                [ { "id": 7, "assets": [
                    { "name": "PCPanel-2.6.0.AppImage", "browser_download_url": "https://x/app", "digest": "sha256:aa" },
                    { "name": "PCPanel-2.6.0-setup.exe", "browser_download_url": "https://x/setup", "digest": "sha256:bb" } ] },
                  { "id": 8, "assets": [ { "name": "PCPanel-2.7-setup.exe", "browser_download_url": "https://x/old" } ] } ]
                """);
        assertEquals(new WindowsInstallerUpdater.InstallerAsset("https://x/setup", "sha256:bb"), WindowsInstallerUpdater.findInstallerAsset(releases, 7));
        assertEquals(new WindowsInstallerUpdater.InstallerAsset("https://x/old", null), WindowsInstallerUpdater.findInstallerAsset(releases, 8));
    }

    /** The signed file with {@code padding} after the DER inside the certificate entry, its lengths updated. */
    private static byte[] withSignaturePadding(byte[] padding) throws IOException {
        var original = signedBytes();
        var entry = certificateEntry(original);
        var tableOffset = certificateTableOffset(original);
        var derLength = (int) u32(original, tableOffset) - 8; // the committed DLL's entry holds the DER exactly
        var entryLength = 8 + derLength + padding.length;
        var tableSize = (entryLength + 7) & ~7;
        var bytes = Arrays.copyOf(original, tableOffset + tableSize);
        System.arraycopy(padding, 0, bytes, tableOffset + 8 + derLength, padding.length);
        var buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
        buffer.putInt(entry + 4, tableSize);
        buffer.putInt(tableOffset, entryLength);
        return bytes;
    }

    private void assertRefused(byte[] bytes, String reason) throws IOException {
        var file = write(bytes);
        var e = assertThrows(AuthenticodeVerifier.InvalidSignatureException.class, () -> AuthenticodeVerifier.verify(file));
        assertTrue(e.getMessage().contains(reason), e.getMessage());
    }

    private Path write(byte[] bytes) throws IOException {
        return Files.write(Files.createTempFile(dir, "signed", ".dll"), bytes);
    }

    private static byte[] signedBytes() throws IOException {
        return Files.readAllBytes(SIGNED);
    }

    private static int optionalHeader(byte[] bytes) {
        return (int) u32(bytes, 0x3c) + 24;
    }

    private static int certificateEntry(byte[] bytes) {
        var optionalHeader = optionalHeader(bytes);
        var magic = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).getShort(optionalHeader) & 0xffff;
        return optionalHeader + (magic == 0x20b ? 112 : 96) + 8 * 4;
    }

    private static int certificateTableOffset(byte[] bytes) {
        return (int) u32(bytes, certificateEntry(bytes));
    }

    /** The RSA signature value: the 512-byte OCTET STRING (04 82 02 00) of the 4096-bit signer key. */
    private static int signatureValueOffset(byte[] bytes) {
        return indexOf(bytes, new byte[] { 0x04, (byte) 0x82, 0x02, 0x00 }, certificateTableOffset(bytes)) + 4;
    }

    /** The DigestInfo prefix for SHA-256 inside SpcIndirectDataContent: OID sha256, NULL, then the 32-byte OCTET STRING. */
    private static byte[] sha256OfPeHashPrefix() {
        return HexFormat.of().parseHex("060960864801650304020105000420");
    }

    private static int indexOf(byte[] haystack, byte[] needle, int from) {
        outer:
        for (var i = from; i <= haystack.length - needle.length; i++) {
            for (var j = 0; j < needle.length; j++) {
                if (haystack[i + j] != needle[j]) {
                    continue outer;
                }
            }
            return i;
        }
        throw new AssertionError("pattern not found");
    }

    private static long u32(byte[] bytes, int offset) {
        return Integer.toUnsignedLong(ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).getInt(offset));
    }

    private static String sha256(byte[] bytes) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
    }
}
