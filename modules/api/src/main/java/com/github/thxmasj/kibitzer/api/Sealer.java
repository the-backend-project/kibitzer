package com.github.thxmasj.kibitzer.api;

import static java.nio.charset.StandardCharsets.UTF_8;

import com.github.thxmasj.backend.http.Headers;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Base64;
import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/// Seals the headers of the credentials of a user's model, so that the API key the user gives with a game is stored in
/// the event log only encrypted, and opens them as the summary is requested. The headers are encrypted with AES-256 in
/// GCM mode, which also tells if a sealed value was changed, and a random nonce of each value.
final class Sealer {

  private static final SecureRandom random = new SecureRandom();
  private static final int nonceLength = 12;
  private static final int tagBits = 128;

  private final SecretKey key;

  private Sealer(byte[] key) {
    if (key.length != 32)
      throw new IllegalArgumentException("The key of the credentials is 32 bytes, not " + key.length);
    this.key = new SecretKeySpec(key, "AES");
  }

  /// A sealer with the key, 32 bytes base64 encoded
  static Sealer of(String key) {
    try {
      return new Sealer(Base64.getDecoder().decode(key.strip()));
    } catch (IllegalArgumentException e) {
      throw new IllegalArgumentException("Environment variable CREDENTIALS_KEY is 32 bytes base64 encoded: " + e.getMessage(), e);
    }
  }

  /// A sealer with a random key, which can't open what it sealed once the process stops
  static Sealer random() {
    byte[] key = new byte[32];
    random.nextBytes(key);
    return new Sealer(key);
  }

  /// The headers sealed, base64url encoded
  String seal(Headers headers) {
    var plain = new StringBuilder();
    headers.forEach((name, value) -> plain.append(name).append('\n').append(value).append('\n'));
    try {
      byte[] nonce = new byte[nonceLength];
      random.nextBytes(nonce);
      Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
      cipher.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(tagBits, nonce));
      byte[] encrypted = cipher.doFinal(plain.toString().getBytes(UTF_8));
      byte[] sealed = new byte[nonceLength + encrypted.length];
      System.arraycopy(nonce, 0, sealed, 0, nonceLength);
      System.arraycopy(encrypted, 0, sealed, nonceLength, encrypted.length);
      return Base64.getUrlEncoder().withoutPadding().encodeToString(sealed);
    } catch (GeneralSecurityException e) {
      throw new IllegalStateException(e);
    }
  }

  /// The headers of the sealed value
  ///
  /// @throws IllegalArgumentException if the value wasn't sealed with this key, e.g. by a process which has stopped
  Headers open(String sealed) {
    String plain;
    try {
      byte[] bytes = Base64.getUrlDecoder().decode(sealed);
      if (bytes.length <= nonceLength)
        throw new IllegalArgumentException("Too short");
      Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
      cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(tagBits, bytes, 0, nonceLength));
      plain = new String(cipher.doFinal(bytes, nonceLength, bytes.length - nonceLength), UTF_8);
    } catch (GeneralSecurityException | IllegalArgumentException e) {
      throw new IllegalArgumentException("The credentials can't be opened, as they were sealed with another key", e);
    }
    String[] lines = plain.split("\n", -1);
    var fields = new ArrayList<Headers.Field>();
    for (int i = 0; i + 1 < lines.length; i += 2)
      fields.add(new Headers.Field(lines[i], lines[i + 1]));
    return Headers.of(fields);
  }

}
