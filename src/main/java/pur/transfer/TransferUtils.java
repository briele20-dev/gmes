package pur.transfer;

import java.math.BigDecimal;
import java.util.Map;

/**
 * 재고이체 Agent 공통 유틸 (Map 값 변환 등).
 */
public final class TransferUtils {

    private static final int MAX_MSG_LEN = 1000;

    private TransferUtils() {
    }

    public static String str(Object v) {
        return v == null ? null : v.toString().trim();
    }

    public static boolean isBlank(String s) {
        return s == null || s.isEmpty();
    }

    /** 재고수량(Number) -> BigDecimal. null/빈값은 0 */
    public static BigDecimal toDecimal(Object v) {
        if (v == null) {
            return BigDecimal.ZERO;
        }
        if (v instanceof BigDecimal) {
            return (BigDecimal) v;
        }
        if (v instanceof Number) {
            return new BigDecimal(v.toString());
        }
        String s = v.toString().trim().replace(",", "");
        return s.isEmpty() ? BigDecimal.ZERO : new BigDecimal(s);
    }

    /** null/빈값은 null 로 두고 나머지는 BigDecimal 로 */
    public static BigDecimal toDecimalOrNull(Object v) {
        return v == null || v.toString().trim().isEmpty() ? null : toDecimal(v);
    }

    public static int toInt(Object v) {
        return v instanceof Number ? ((Number) v).intValue() : (v == null ? 0 : Integer.parseInt(v.toString()));
    }

    public static String plain(BigDecimal v) {
        return v == null ? null : v.stripTrailingZeros().toPlainString();
    }

    public static void putIfBlank(Map<String, Object> map, String key, String value) {
        if (isBlank(str(map.get(key))) && !isBlank(value)) {
            map.put(key, value);
        }
    }

    /** STOCK_PROCESS_FCT 메시지 컬럼 길이에 맞춰 자른다 */
    public static String cut(String s) {
        return s == null || s.length() <= MAX_MSG_LEN ? s : s.substring(0, MAX_MSG_LEN);
    }

    public static void increase(Map<String, Object> summary, String key) {
        Object cur = summary.get(key);
        summary.put(key, (cur instanceof Integer ? (Integer) cur : 0) + 1);
    }
}
