package app.resourcehub.policies.business.utils;

import app.resourcehub.policies.business.structs.PenaltyEffect;
import app.resourcehub.policies.business.structs.PolicyParameters;
import app.resourcehub.shared.business.structs.PolicyType;
import java.util.LinkedHashMap;
import java.util.Map;

public final class PolicyParametersCodecUtils {

    private PolicyParametersCodecUtils() {
        throw new UnsupportedOperationException("Utility class");
    }

    public static String toJson(PolicyType type, PolicyParameters p) {
        if (type == null || p == null) {
            return "{}";
        }
        StringBuilder sb = new StringBuilder(128);
        sb.append('{');
        boolean first = true;
        if (type == PolicyType.BOOKING_WINDOW) {
            first = appendInt(sb, first, "minAdvanceMinutes", p.minAdvanceMinutes());
            first = appendInt(sb, first, "maxAdvanceMinutes", p.maxAdvanceMinutes());
            first = appendInt(sb, first, "minDurationMinutes", p.minDurationMinutes());
            appendInt(sb, first, "maxDurationMinutes", p.maxDurationMinutes());
        } else if (type == PolicyType.QUOTA) {
            first = appendInt(sb, first, "maxActiveReservations", p.maxActiveReservations());
            appendInt(sb, first, "rollingWindowHours", p.rollingWindowHours());
        } else if (type == PolicyType.CANCELLATION) {
            first = appendInt(sb, first, "minCancelAdvanceMinutes", p.minCancelAdvanceMinutes());
            appendInt(sb, first, "refundPercentage", p.refundPercentage());
        } else if (type == PolicyType.PRIORITY) {
            appendInt(sb, first, "priorityWeight", p.priorityWeight());
        } else if (type == PolicyType.APPROVAL_RULE) {
            first = appendBool(sb, first, "requireApproval", p.requireApproval());
            appendInt(sb, first, "minDurationTriggerMinutes", p.minDurationTriggerMinutes());
        } else if (type == PolicyType.PENALTY) {
            if (p.penaltyEffect() != null) {
                first = appendStr(sb, first, "penaltyEffect", p.penaltyEffect().name());
            }
            first = appendInt(sb, first, "restrictionDurationHours", p.restrictionDurationHours());
            first = appendInt(sb, first, "quotaDebitCount", p.quotaDebitCount());
            first = appendLong(sb, first, "penaltyAmountMinor", p.penaltyAmountMinor());
            if (p.currencyCode() != null) {
                first = appendStr(sb, first, "currencyCode", p.currencyCode());
            }
            appendInt(sb, first, "noShowThreshold", p.noShowThreshold());
        }
        sb.append('}');
        return sb.toString();
    }

    public static PolicyParameters fromJson(PolicyType type, String json) {
        Map<String, String> kv = parseFlatJsonObject(json);
        return new PolicyParameters(
            intVal(kv, "minAdvanceMinutes"),
            intVal(kv, "maxAdvanceMinutes"),
            intVal(kv, "minDurationMinutes"),
            intVal(kv, "maxDurationMinutes"),
            intVal(kv, "maxActiveReservations"),
            intVal(kv, "rollingWindowHours"),
            intVal(kv, "minCancelAdvanceMinutes"),
            intVal(kv, "refundPercentage"),
            intVal(kv, "priorityWeight"),
            boolVal(kv, "requireApproval"),
            intVal(kv, "minDurationTriggerMinutes"),
            kv.containsKey("penaltyEffect") ? PenaltyEffect.valueOf(kv.get("penaltyEffect")) : null,
            intVal(kv, "restrictionDurationHours"),
            intVal(kv, "quotaDebitCount"),
            longVal(kv, "penaltyAmountMinor"),
            kv.get("currencyCode"),
            intVal(kv, "noShowThreshold")
        );
    }

    private static Map<String, String> parseFlatJsonObject(String json) {
        Map<String, String> result = new LinkedHashMap<>();
        if (json == null || json.isBlank()) {
            return result;
        }
        String trimmed = json.trim();
        if (!trimmed.startsWith("{") || !trimmed.endsWith("}")) {
            return result;
        }
        String body = trimmed.substring(1, trimmed.length() - 1).trim();
        if (body.isEmpty()) {
            return result;
        }
        int i = 0;
        while (i < body.length()) {
            while (i < body.length() && (Character.isWhitespace(body.charAt(i)) || body.charAt(i) == ',')) {
                i++;
            }
            if (i >= body.length() || body.charAt(i) != '"') {
                break;
            }
            int keyEnd = findClosingQuote(body, i + 1);
            if (keyEnd < 0) {
                break;
            }
            String key = unescape(body.substring(i + 1, keyEnd));
            i = keyEnd + 1;
            while (i < body.length() && (Character.isWhitespace(body.charAt(i)) || body.charAt(i) == ':')) {
                i++;
            }
            if (i >= body.length()) {
                break;
            }
            if (body.charAt(i) == '"') {
                int valEnd = findClosingQuote(body, i + 1);
                if (valEnd < 0) {
                    break;
                }
                result.put(key, unescape(body.substring(i + 1, valEnd)));
                i = valEnd + 1;
            } else {
                int valEnd = i;
                while (valEnd < body.length() && body.charAt(valEnd) != ',' && body.charAt(valEnd) != '}') {
                    valEnd++;
                }
                String raw = body.substring(i, valEnd).trim();
                if (!"null".equals(raw) && !raw.isEmpty()) {
                    result.put(key, raw);
                }
                i = valEnd;
            }
        }
        return result;
    }

    private static int findClosingQuote(String s, int start) {
        for (int i = start; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '\\') {
                i++;
            } else if (c == '"') {
                return i;
            }
        }
        return -1;
    }

    private static String unescape(String s) {
        return s.replace("\\\"", "\"").replace("\\\\", "\\");
    }

    private static Integer intVal(Map<String, String> kv, String key) {
        String v = kv.get(key);
        return v != null ? Integer.valueOf(v) : null;
    }

    private static Long longVal(Map<String, String> kv, String key) {
        String v = kv.get(key);
        return v != null ? Long.valueOf(v) : null;
    }

    private static Boolean boolVal(Map<String, String> kv, String key) {
        String v = kv.get(key);
        return v != null ? Boolean.valueOf(v) : null;
    }

    private static boolean appendInt(StringBuilder sb, boolean first, String key, Integer val) {
        if (val == null) {
            return first;
        }
        if (!first) {
            sb.append(',');
        }
        sb.append('"').append(key).append("\":").append(val);
        return false;
    }

    private static boolean appendLong(StringBuilder sb, boolean first, String key, Long val) {
        if (val == null) {
            return first;
        }
        if (!first) {
            sb.append(',');
        }
        sb.append('"').append(key).append("\":").append(val);
        return false;
    }

    private static boolean appendBool(StringBuilder sb, boolean first, String key, Boolean val) {
        if (val == null) {
            return first;
        }
        if (!first) {
            sb.append(',');
        }
        sb.append('"').append(key).append("\":").append(val);
        return false;
    }

    private static boolean appendStr(StringBuilder sb, boolean first, String key, String val) {
        if (val == null) {
            return first;
        }
        if (!first) {
            sb.append(',');
        }
        sb.append('"').append(key).append("\":\"").append(val.replace("\\", "\\\\").replace("\"", "\\\"")).append('"');
        return false;
    }
}
