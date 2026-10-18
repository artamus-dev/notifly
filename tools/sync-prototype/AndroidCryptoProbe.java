// Throwaway shell probe, not an Android app or a production key-storage implementation.
import android.os.Build;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.SecureRandom;
import java.security.Signature;
import java.security.spec.ECGenParameterSpec;
import java.security.spec.MGF1ParameterSpec;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.X509EncodedKeySpec;
import java.util.Arrays;
import java.util.Base64;
import javax.crypto.AEADBadTagException;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.OAEPParameterSpec;
import javax.crypto.spec.PSource;
import javax.crypto.spec.SecretKeySpec;
import org.json.JSONObject;

public final class AndroidCryptoProbe {
    private static byte[] bytes(JSONObject value, String key) throws Exception {
        return Base64.getUrlDecoder().decode(value.getString(key));
    }

    private static String encode(byte[] bytes) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    // WebCrypto ES256 uses fixed-width r||s; Android SHA256withECDSA uses ASN.1 DER.
    private static byte[] der(byte[] raw) {
        if (raw.length != 64) throw new IllegalArgumentException("expected ES256 signature");
        byte[] r = new BigInteger(1, Arrays.copyOfRange(raw, 0, 32)).toByteArray();
        byte[] s = new BigInteger(1, Arrays.copyOfRange(raw, 32, 64)).toByteArray();
        byte[] result = new byte[6 + r.length + s.length];
        result[0] = 0x30; result[1] = (byte) (result.length - 2);
        result[2] = 2; result[3] = (byte) r.length;
        System.arraycopy(r, 0, result, 4, r.length);
        result[4 + r.length] = 2; result[5 + r.length] = (byte) s.length;
        System.arraycopy(s, 0, result, 6 + r.length, s.length);
        return result;
    }

    public static void main(String[] args) throws Exception {
        JSONObject input = new JSONObject(new String(Files.readAllBytes(Paths.get(args[0])), StandardCharsets.UTF_8));
        Signature signature = Signature.getInstance("SHA256withECDSA");
        signature.initVerify(KeyFactory.getInstance("EC").generatePublic(new X509EncodedKeySpec(bytes(input, "publicSpki"))));
        byte[] message = input.getString("signingInput").getBytes(StandardCharsets.UTF_8);
        signature.update(message);
        if (!signature.verify(der(bytes(input, "signature")))) throw new AssertionError("WebCrypto signature rejected");

        byte[] key = bytes(input, "key");
        Cipher aes = Cipher.getInstance("AES/GCM/NoPadding");
        aes.init(Cipher.DECRYPT_MODE, new SecretKeySpec(key, "AES"), new GCMParameterSpec(128, bytes(input, "iv")));
        aes.updateAAD(bytes(input, "aad"));
        byte[] plaintext = aes.doFinal(bytes(input, "ciphertext"));
        if (!input.getString("plaintext").equals(new String(plaintext, StandardCharsets.UTF_8))) throw new AssertionError("plaintext mismatch");
        aes.init(Cipher.DECRYPT_MODE, new SecretKeySpec(key, "AES"), new GCMParameterSpec(128, bytes(input, "iv")));
        aes.updateAAD(bytes(input, "aad"));
        byte[] corrupted = bytes(input, "ciphertext"); corrupted[0] ^= 1;
        try { aes.doFinal(corrupted); throw new AssertionError("tampering accepted"); }
        catch (AEADBadTagException expected) { }

        OAEPParameterSpec oaep = new OAEPParameterSpec("SHA-256", "MGF1", MGF1ParameterSpec.SHA256, PSource.PSpecified.DEFAULT);
        Cipher rsa = Cipher.getInstance("RSA/ECB/OAEPWithSHA-256AndMGF1Padding");
        rsa.init(Cipher.DECRYPT_MODE, KeyFactory.getInstance("RSA").generatePrivate(
            new PKCS8EncodedKeySpec(bytes(input, "wrappingPrivatePkcs8"))), oaep);
        if (!Arrays.equals(key, rsa.doFinal(bytes(input, "wrappedKey")))) throw new AssertionError("wrapped key mismatch");
        rsa.init(Cipher.ENCRYPT_MODE, KeyFactory.getInstance("RSA").generatePublic(
            new X509EncodedKeySpec(bytes(input, "wrappingPublicSpki"))), oaep);
        byte[] wrapped = rsa.doFinal(key);

        KeyPairGenerator generator = KeyPairGenerator.getInstance("EC");
        generator.initialize(new ECGenParameterSpec("secp256r1"));
        KeyPair androidKey = generator.generateKeyPair();
        signature.initSign(androidKey.getPrivate()); signature.update(message);
        byte[] androidSignature = signature.sign();
        byte[] nextIv = new byte[12]; new SecureRandom().nextBytes(nextIv);
        aes.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "AES"), new GCMParameterSpec(128, nextIv));
        aes.updateAAD(bytes(input, "aad"));
        JSONObject result = new JSONObject();
        result.put("api", Build.VERSION.SDK_INT);
        result.put("signatureProvider", signature.getProvider().getName());
        result.put("cipherProvider", aes.getProvider().getName());
        result.put("webCryptoSignatureVerified", true); result.put("aesDecrypted", true);
        result.put("tamperedRejected", true); result.put("wrappedKeyDecrypted", true);
        result.put("publicSpki", encode(androidKey.getPublic().getEncoded()));
        result.put("signatureDer", encode(androidSignature));
        result.put("iv", encode(nextIv)); result.put("ciphertext", encode(aes.doFinal(plaintext)));
        result.put("wrappedKey", encode(wrapped));
        System.out.println(result.toString());
    }
}
