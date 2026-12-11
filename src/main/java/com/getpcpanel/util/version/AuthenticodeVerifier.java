package com.getpcpanel.util.version;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.math.BigInteger;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.channels.FileChannel;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.Signature;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;

/**
 * Verifies the Authenticode signature of a Windows PE file (an {@code .exe} or {@code .dll}) in pure Java and
 * returns the certificate that signed it.
 *
 * <p>It checks what makes a signature intact, not whether Windows trusts the certificate: the file's
 * Authenticode hash equals the digest the signature covers, the signed attributes carry that digest, and the
 * signer's public key verifies the signature over them. Whether the signer is acceptable is the caller's
 * decision, by its public key ({@link #publicKeySha256}); the self-updater pins it in {@link UpdateSource}.
 * Pinning the key rather than asking Windows is what lets a release signed with SignPath's test certificate,
 * which no root store trusts, be verified at all.
 *
 * <p>Strict on purpose: exactly one signer, SHA-256 or stronger, one certificate entry that ends the file
 * (so no unhashed bytes follow it), definite-length DER only. Anything else is rejected rather than
 * interpreted. The RFC 3161 counter-signature in the unsigned attributes is ignored: a pinned key needs no
 * timestamp to outlive its certificate.
 */
public final class AuthenticodeVerifier {
    private static final String OID_SIGNED_DATA = "1.2.840.113549.1.7.2";
    private static final String OID_SPC_INDIRECT_DATA = "1.3.6.1.4.1.311.2.1.4";
    private static final String OID_CONTENT_TYPE = "1.2.840.113549.1.9.3";
    private static final String OID_MESSAGE_DIGEST = "1.2.840.113549.1.9.4";
    private static final String OID_RSA = "1.2.840.113549.1.1.1";
    private static final String OID_EC = "1.2.840.10045.2.1";

    private static final Map<String, String> DIGESTS = Map.of(
            "2.16.840.1.101.3.4.2.1", "SHA-256",
            "2.16.840.1.101.3.4.2.2", "SHA-384",
            "2.16.840.1.101.3.4.2.3", "SHA-512");
    /** Signature algorithm OIDs that name their digest themselves, as JCA signature names. */
    private static final Map<String, String> SIGNATURES = Map.of(
            "1.2.840.113549.1.1.11", "SHA256withRSA",
            "1.2.840.113549.1.1.12", "SHA384withRSA",
            "1.2.840.113549.1.1.13", "SHA512withRSA",
            "1.2.840.10045.4.3.2", "SHA256withECDSA",
            "1.2.840.10045.4.3.3", "SHA384withECDSA",
            "1.2.840.10045.4.3.4", "SHA512withECDSA");

    private static final int WIN_CERT_REVISION_2_0 = 0x0200;
    private static final int WIN_CERT_TYPE_PKCS_SIGNED_DATA = 0x0002;
    private static final int PE32 = 0x10b;
    private static final int PE32_PLUS = 0x20b;
    private static final int CERTIFICATE_TABLE_INDEX = 4;

    private AuthenticodeVerifier() {
    }

    /** The signature of a file is missing, malformed, uses an algorithm we do not accept, or does not verify. */
    public static class InvalidSignatureException extends Exception {
        public InvalidSignatureException(String message) {
            super(message);
        }
    }

    /** Verify the file's signature and return the certificate that signed it. */
    public static X509Certificate verify(Path file) throws IOException, InvalidSignatureException {
        try (var channel = FileChannel.open(file, StandardOpenOption.READ)) {
            var layout = PeLayout.read(channel);
            var pkcs7 = readSignature(channel, layout);
            return verifySignedData(channel, layout, pkcs7);
        } catch (GeneralSecurityException e) {
            throw new InvalidSignatureException("The signature could not be checked: " + e.getMessage());
        } catch (MalformedSignature e) {
            throw new InvalidSignatureException(e.getMessage());
        }
    }

    /** SHA-256 of the certificate's SubjectPublicKeyInfo, lower-case hex: what {@link UpdateSource} pins. */
    public static String publicKeySha256(X509Certificate certificate) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(certificate.getPublicKey().getEncoded()));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("SHA-256 is unavailable", e);
        }
    }

    /** Where the PE header fields that Authenticode leaves out of its hash are, and where the signature is. */
    private record PeLayout(long size, long checksumOffset, long certificateEntryOffset, long certificateTableOffset, long certificateTableSize) {
        static PeLayout read(FileChannel channel) throws IOException, InvalidSignatureException {
            var size = channel.size();
            var peOffset = u32(channel, 0x3c, "the DOS header");
            if (peOffset + 24 + 2 > size || u32(channel, peOffset, "the PE signature") != 0x00004550L) {
                throw new InvalidSignatureException("The file is not a Windows executable.");
            }
            var optionalHeader = peOffset + 24;
            var magic = u16(channel, optionalHeader);
            var directories = switch (magic) {
                case PE32 -> optionalHeader + 96;
                case PE32_PLUS -> optionalHeader + 112;
                default -> throw new InvalidSignatureException("The file has an unknown PE optional header.");
            };
            var directoryCount = u32(channel, directories - 4, "the data directory count");
            if (directoryCount <= CERTIFICATE_TABLE_INDEX) {
                throw new InvalidSignatureException("The file has no certificate table.");
            }
            var entry = directories + 8L * CERTIFICATE_TABLE_INDEX;
            var tableOffset = u32(channel, entry, "the certificate table entry");
            var tableSize = u32(channel, entry + 4, "the certificate table entry");
            if (tableOffset == 0 || tableSize == 0) {
                throw new InvalidSignatureException("The file is not signed.");
            }
            // Nothing may follow the table: those bytes would be outside the hash. The table also has to lie past
            // the headers whose fields are skipped, or the ranges below would overlap.
            if (tableOffset < entry + 8 || tableOffset + tableSize != size) {
                throw new InvalidSignatureException("The certificate table is not at the end of the file.");
            }
            return new PeLayout(size, optionalHeader + 64, entry, tableOffset, tableSize);
        }
    }

    private static byte[] readSignature(FileChannel channel, PeLayout layout) throws IOException, InvalidSignatureException {
        var length = u32(channel, layout.certificateTableOffset(), "the certificate entry");
        var revision = u16(channel, layout.certificateTableOffset() + 4);
        var type = u16(channel, layout.certificateTableOffset() + 6);
        if (revision != WIN_CERT_REVISION_2_0 || type != WIN_CERT_TYPE_PKCS_SIGNED_DATA) {
            throw new InvalidSignatureException("The certificate entry is not an Authenticode signature.");
        }
        // One entry, padded to eight bytes, filling the table: a second entry would be unverified bytes.
        if (length <= 8 || ((length + 7) & ~7L) != layout.certificateTableSize()) {
            throw new InvalidSignatureException("The certificate table holds something besides one signature.");
        }
        var data = ByteBuffer.allocate((int) (length - 8));
        readFully(channel, data, layout.certificateTableOffset() + 8);
        return data.array();
    }

    /** The Authenticode hash: the whole file except the checksum, the certificate table entry and the table itself. */
    private static byte[] peHash(FileChannel channel, PeLayout layout, String algorithm) throws IOException, GeneralSecurityException {
        var digest = MessageDigest.getInstance(algorithm);
        hashRange(channel, digest, 0, layout.checksumOffset());
        hashRange(channel, digest, layout.checksumOffset() + 4, layout.certificateEntryOffset());
        hashRange(channel, digest, layout.certificateEntryOffset() + 8, layout.certificateTableOffset());
        return digest.digest();
    }

    private static void hashRange(FileChannel channel, MessageDigest digest, long from, long to) throws IOException {
        var buffer = ByteBuffer.allocate(1 << 16);
        var position = from;
        while (position < to) {
            buffer.clear().limit((int) Math.min(buffer.capacity(), to - position));
            var read = channel.read(buffer, position);
            if (read < 0) {
                throw new IOException("Unexpected end of file");
            }
            digest.update(buffer.array(), 0, read);
            position += read;
        }
    }

    private static X509Certificate verifySignedData(FileChannel channel, PeLayout layout, byte[] pkcs7)
            throws IOException, InvalidSignatureException, GeneralSecurityException {
        // The entry's length may include zeros that align it to eight bytes; anything else after the DER is refused.
        var contentInfo = Der.parse(pkcs7, 0);
        if (pkcs7.length - contentInfo.end() > 7 || !isZero(pkcs7, contentInfo.end(), pkcs7.length)) {
            throw new InvalidSignatureException("The signature has trailing data.");
        }
        var contentInfoParts = contentInfo.sequence();
        expectOid(contentInfoParts.get(0), OID_SIGNED_DATA, "signed data");
        var signedData = contentInfoParts.get(1).explicit(0).sequence();
        if (signedData.size() < 4) {
            throw new InvalidSignatureException("The signature is malformed.");
        }

        // SignedData: version, digestAlgorithms, encapContentInfo, [0] certificates, [1] crls, signerInfos.
        var encapContent = signedData.get(2).sequence();
        expectOid(encapContent.get(0), OID_SPC_INDIRECT_DATA, "Authenticode content");
        var indirectData = encapContent.get(1).explicit(0);
        var digestInfo = indirectData.sequence().get(1).sequence();
        var fileDigestAlgorithm = digestName(digestInfo.get(0).sequence().get(0));
        var signedFileDigest = digestInfo.get(1).octets();

        var certificates = new ArrayList<X509Certificate>();
        var signerInfos = (Der) null;
        for (var part : signedData.subList(3, signedData.size())) {
            if (part.tag() == 0xA0) {
                var factory = CertificateFactory.getInstance("X.509");
                for (var cert : part.children()) {
                    certificates.add((X509Certificate) factory.generateCertificate(new ByteArrayInputStream(cert.encoded())));
                }
            } else if (part.tag() == 0x31) {
                signerInfos = part;
            }
        }
        if (signerInfos == null || signerInfos.children().size() != 1) {
            throw new InvalidSignatureException("The signature does not have exactly one signer.");
        }

        // SignerInfo: version, issuerAndSerialNumber, digestAlgorithm, [0] signedAttrs, signatureAlgorithm, signature.
        var signerInfo = signerInfos.children().getFirst().sequence();
        var issuerAndSerial = signerInfo.get(1).sequence();
        var signer = certificates.stream()
                                 .filter(c -> Arrays.equals(c.getIssuerX500Principal().getEncoded(), issuerAndSerial.get(0).encoded()))
                                 .filter(c -> c.getSerialNumber().equals(new BigInteger(issuerAndSerial.get(1).value())))
                                 .findFirst()
                                 .orElseThrow(() -> new InvalidSignatureException("The signer's certificate is not in the signature."));
        var signerDigestAlgorithm = digestName(signerInfo.get(2).sequence().get(0));
        var signedAttributes = signerInfo.get(3);
        if (signedAttributes.tag() != 0xA0) {
            throw new InvalidSignatureException("The signature has no signed attributes.");
        }

        // The signed attributes must name the Authenticode content and carry its digest. That digest covers the
        // content octets of SpcIndirectDataContent, without its own tag and length (an Authenticode peculiarity).
        byte[] messageDigest = null;
        String contentType = null;
        for (var attribute : signedAttributes.children()) {
            var parts = attribute.sequence();
            var type = parts.get(0).oid();
            var values = parts.get(1).children();
            if (values.size() != 1) {
                continue;
            }
            if (OID_MESSAGE_DIGEST.equals(type)) {
                messageDigest = values.getFirst().octets();
            } else if (OID_CONTENT_TYPE.equals(type)) {
                contentType = values.getFirst().oid();
            }
        }
        if (!OID_SPC_INDIRECT_DATA.equals(contentType) || messageDigest == null) {
            throw new InvalidSignatureException("The signed attributes do not describe Authenticode content.");
        }
        var contentDigest = MessageDigest.getInstance(signerDigestAlgorithm).digest(indirectData.value());
        if (!MessageDigest.isEqual(contentDigest, messageDigest)) {
            throw new InvalidSignatureException("The signed content does not match its digest.");
        }

        // The signature is over the signed attributes encoded as a SET, not with the [0] tag they carry here.
        var toVerify = signedAttributes.encoded().clone();
        toVerify[0] = 0x31;
        var verifier = Signature.getInstance(signatureName(signerInfo.get(4).sequence().get(0), signerDigestAlgorithm));
        verifier.initVerify(signer.getPublicKey());
        verifier.update(toVerify);
        if (!verifier.verify(signerInfo.get(5).octets())) {
            throw new InvalidSignatureException("The signature does not verify.");
        }

        // Only now, with the signed digest proven authentic, compare it with the file itself.
        if (!MessageDigest.isEqual(peHash(channel, layout, fileDigestAlgorithm), signedFileDigest)) {
            throw new InvalidSignatureException("The file was changed after it was signed.");
        }
        return signer;
    }

    private static boolean isZero(byte[] data, int from, int to) {
        for (var i = from; i < to; i++) {
            if (data[i] != 0) {
                return false;
            }
        }
        return true;
    }

    private static String digestName(Der oid) throws InvalidSignatureException {
        var name = DIGESTS.get(oid.oid());
        if (name == null) {
            throw new InvalidSignatureException("The signature uses an unsupported digest (" + oid.oid() + ").");
        }
        return name;
    }

    private static String signatureName(Der oid, String digest) throws InvalidSignatureException {
        var id = oid.oid();
        var named = SIGNATURES.get(id);
        if (named != null) {
            if (!named.startsWith(digest.replace("-", ""))) {
                throw new InvalidSignatureException("The signature algorithm and digest disagree.");
            }
            return named;
        }
        var prefix = digest.replace("-", "");
        return switch (id) {
            case OID_RSA -> prefix + "withRSA";
            case OID_EC -> prefix + "withECDSA";
            default -> throw new InvalidSignatureException("The signature uses an unsupported algorithm (" + id + ").");
        };
    }

    private static void expectOid(Der der, String oid, String what) throws InvalidSignatureException {
        if (!oid.equals(der.oid())) {
            throw new InvalidSignatureException("The signature is not " + what + ".");
        }
    }

    private static long u32(FileChannel channel, long position, String what) throws IOException, InvalidSignatureException {
        var buffer = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN);
        if (position < 0 || position + 4 > channel.size()) {
            throw new InvalidSignatureException("The file is too short for " + what + ".");
        }
        readFully(channel, buffer, position);
        return Integer.toUnsignedLong(buffer.getInt(0));
    }

    private static int u16(FileChannel channel, long position) throws IOException, InvalidSignatureException {
        var buffer = ByteBuffer.allocate(2).order(ByteOrder.LITTLE_ENDIAN);
        if (position < 0 || position + 2 > channel.size()) {
            throw new InvalidSignatureException("The file is too short for its PE header.");
        }
        readFully(channel, buffer, position);
        return Short.toUnsignedInt(buffer.getShort(0));
    }

    private static void readFully(FileChannel channel, ByteBuffer buffer, long position) throws IOException {
        while (buffer.hasRemaining()) {
            if (channel.read(buffer, position + buffer.position()) < 0) {
                throw new IOException("Unexpected end of file");
            }
        }
    }

    /**
     * One DER element inside {@code data}: its tag, where its value starts and where the element ends. Only what
     * Authenticode needs: single-byte tags and definite lengths; anything else is rejected as malformed.
     */
    record Der(byte[] data, int start, int tag, int valueStart, int end) {
        static Der parse(byte[] data, int offset) throws InvalidSignatureException {
            if (offset + 2 > data.length) {
                throw malformed();
            }
            var tag = data[offset] & 0xff;
            if ((tag & 0x1f) == 0x1f) {
                throw malformed();
            }
            var first = data[offset + 1] & 0xff;
            var position = offset + 2;
            long length;
            if (first < 0x80) {
                length = first;
            } else {
                var count = first & 0x7f;
                if (count == 0 || count > 4 || position + count > data.length) {
                    throw malformed(); // indefinite length, or longer than any signature
                }
                length = 0;
                for (var i = 0; i < count; i++) {
                    length = (length << 8) | (data[position++] & 0xff);
                }
            }
            if (position + length > data.length) {
                throw malformed();
            }
            return new Der(data, offset, tag, position, (int) (position + length));
        }

        private static InvalidSignatureException malformed() {
            return new InvalidSignatureException("The signature is malformed.");
        }

        byte[] encoded() {
            return Arrays.copyOfRange(data, start, end);
        }

        byte[] value() {
            return Arrays.copyOfRange(data, valueStart, end);
        }

        List<Der> children() throws InvalidSignatureException {
            if ((tag & 0x20) == 0) {
                throw malformed();
            }
            var result = new ArrayList<Der>();
            var position = valueStart;
            while (position < end) {
                var child = parse(data, position);
                if (child.end() > end) {
                    throw malformed();
                }
                result.add(child);
                position = child.end();
            }
            return result;
        }

        List<Der> sequence() throws InvalidSignatureException {
            if (tag != 0x30) {
                throw malformed();
            }
            var result = children();
            if (result.isEmpty()) {
                throw malformed();
            }
            return new IndexCheckedList(result);
        }

        Der explicit(int number) throws InvalidSignatureException {
            var children = children();
            if (tag != (0xA0 | number) || children.size() != 1) {
                throw malformed();
            }
            return children.getFirst();
        }

        byte[] octets() throws InvalidSignatureException {
            if (tag != 0x04) {
                throw malformed();
            }
            return value();
        }

        String oid() throws InvalidSignatureException {
            if (tag != 0x06 || end == valueStart) {
                throw malformed();
            }
            var result = new StringBuilder();
            var value = 0L;
            var firstArc = true;
            for (var i = valueStart; i < end; i++) {
                var b = data[i] & 0xff;
                if (value > (Long.MAX_VALUE >> 7)) {
                    throw malformed();
                }
                value = (value << 7) | (b & 0x7f);
                if ((b & 0x80) == 0) {
                    if (firstArc) {
                        var top = Math.min(value / 40, 2);
                        result.append(top).append('.').append(value - top * 40);
                        firstArc = false;
                    } else {
                        result.append('.').append(value);
                    }
                    value = 0;
                }
            }
            if ((data[end - 1] & 0x80) != 0) {
                throw malformed();
            }
            return result.toString();
        }
    }

    /** A list whose out-of-range {@code get} is a malformed signature rather than an unchecked exception. */
    private static final class IndexCheckedList extends java.util.AbstractList<Der> {
        private final List<Der> items;

        IndexCheckedList(List<Der> items) {
            this.items = items;
        }

        @Override
        public Der get(int index) {
            if (index < 0 || index >= items.size()) {
                throw new MalformedSignature();
            }
            return items.get(index);
        }

        @Override
        public int size() {
            return items.size();
        }
    }

    /** Thrown from {@link IndexCheckedList#get}, which cannot throw a checked exception; turned into one in {@link #verify}. */
    private static final class MalformedSignature extends RuntimeException {
        MalformedSignature() {
            super("The signature is malformed.", null, false, false);
        }
    }
}
