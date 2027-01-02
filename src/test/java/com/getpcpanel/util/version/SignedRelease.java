package com.getpcpanel.util.version;

import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.Signature;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;

import tools.jackson.databind.node.JsonNodeFactory;

/** A development build 3.0.12 on GitHub with one file, signed with a key made for it. */
final class SignedRelease {
    static final String TAG = "snapshot-3.0.12";
    private final KeyPair key;
    private final String fileName;
    private final Version version = new Version(1, TAG, "", "v3.0-SNAPSHOT Pre-Release (12)", true);
    private String notes = "";

    SignedRelease(String fileName, byte[] contents) throws Exception {
        key = KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
        this.fileName = fileName;
        sign("3.0.12", fileName, contents);
    }

    void sign(String manifestVersion, String name, byte[] contents) throws Exception {
        var sha256 = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(contents));
        var manifest = "{\"version\": \"%s\", \"tags\": [\"%s\"], \"files\": [{\"name\": \"%s\", \"sha256\": \"%s\", \"size\": %d}]}"
                .formatted(manifestVersion, TAG, name, sha256, contents.length).getBytes();
        var signer = Signature.getInstance("Ed25519");
        signer.initSign(key.getPrivate());
        signer.update(manifest);
        var base64 = Base64.getEncoder();
        notes = "Changes <!-- pcpanel-update-manifest " + base64.encodeToString(manifest) + " " + base64.encodeToString(signer.sign()) + " -->";
    }

    void unsign() {
        notes = "Changes";
    }

    List<String> trusted() {
        return List.of(Base64.getEncoder().encodeToString(key.getPublic().getEncoded()));
    }

    ReleaseChoice choice() {
        var json = JsonNodeFactory.instance.objectNode().put("body", notes);
        json.putArray("assets").addObject().put("name", fileName).put("browser_download_url", "https://github.com/o/r/releases/download/x/" + fileName);
        return new ReleaseChoice(version, json);
    }
}
