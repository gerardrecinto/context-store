package contextstore;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;

/** Who may see what, decided per key and per purpose. Unknown keys are treated as sensitive. */
final class Policy {
    enum Sensitivity { PUBLIC, PERSONAL, SENSITIVE }

    enum Purpose { SUPPORT, PERSONALIZATION, ANALYTICS }

    enum Decision { ALLOW, MASK, DENY }

    private static final Map<String, Sensitivity> KEYS = new LinkedHashMap<>();

    static {
        KEYS.put("profile_update.email", Sensitivity.PERSONAL);
        KEYS.put("profile_update.business_type", Sensitivity.PERSONAL);
        KEYS.put("profile_update.filing_status", Sensitivity.SENSITIVE);
        KEYS.put("preference.", Sensitivity.PUBLIC);
        KEYS.put("activity.", Sensitivity.PERSONAL);
        KEYS.put("support_contact.", Sensitivity.PERSONAL);
    }

    private Policy() {}

    static Sensitivity sensitivity(String key) {
        String best = null;
        for (String prefix : KEYS.keySet()) {
            if (key.startsWith(prefix) && (best == null || prefix.length() > best.length())) best = prefix;
        }
        return best == null ? Sensitivity.SENSITIVE : KEYS.get(best);
    }

    static Decision decide(Purpose purpose, Sensitivity s) {
        return switch (purpose) {
            case SUPPORT -> Decision.ALLOW;
            case PERSONALIZATION -> s == Sensitivity.SENSITIVE ? Decision.DENY : Decision.ALLOW;
            case ANALYTICS -> switch (s) {
                case PUBLIC -> Decision.ALLOW;
                case PERSONAL -> Decision.MASK;
                case SENSITIVE -> Decision.DENY;
            };
        };
    }

    static String mask(String value) {
        try {
            byte[] d = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
            return "h:" + HexFormat.of().formatHex(d, 0, 4);
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
