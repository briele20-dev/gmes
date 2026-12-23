package pur.transfer;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.DateTimeException;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 재고이체 Agent 공통 유틸 (Map 값 변환 등).
 */
public final class TransferUtils {

    private static final Logger LOG = LoggerFactory.getLogger(TransferUtils.class);

    private static final int MAX_MSG_LEN = 1000;

    /** 년월일[시분[초[.소수]]][시간대]. 구분자(- / . : T 공백)는 있어도 없어도 된다 */
    private static final Pattern DATETIME = Pattern.compile(
            "(\\d{4})[-/.]?(\\d{2})[-/.]?(\\d{2})"
            + "(?:[T ]?(\\d{2}):?(\\d{2})(?::?(\\d{2})(?:[.,]?\\d{1,9})?)?(Z|[+-]\\d{2}:?\\d{2})?)?");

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

    /**
     * EMS 일시 -> Timestamp (DATE 컬럼 적재용, 초 단위). null/빈값, 해석할 수 없는 값은 null.
     * 초 미만은 버린다 (DB 가 DATE 로 바꾸면서 반올림하지 않도록).
     * 예 : 20261129090000, 20261129, 2026-11-29 09:00:00.123, 2026-11-29T09:00:00+09:00
     * 시간대가 붙어 있으면 서버 시간대로 바꾸고, 없으면 값 그대로 쓴다.
     */
    public static Timestamp toTimestampOrNull(Object v) {
        if (v instanceof Timestamp) {
            return truncate(((Timestamp) v).toLocalDateTime());
        }
        if (v instanceof Date) {
            return truncate(new Timestamp(((Date) v).getTime()).toLocalDateTime());
        }
        String s = str(v);
        if (isBlank(s)) {
            return null;
        }
        Matcher m = DATETIME.matcher(s);
        if (!m.matches()) {
            return null;
        }
        try {
            LocalDateTime dt = LocalDateTime.of(part(m, 1), part(m, 2), part(m, 3),
                    part(m, 4), part(m, 5), part(m, 6));
            if (m.group(7) != null) {
                dt = dt.atOffset(ZoneOffset.of(m.group(7)))
                        .atZoneSameInstant(ZoneId.systemDefault()).toLocalDateTime();
            }
            return truncate(dt);
        } catch (DateTimeException e) {
            return null;   // 13월, 25시 등
        }
    }

    /**
     * row 의 EMS 일시 컬럼을 Timestamp 로 바꾼다.
     * 일시는 이체 판단에 쓰지 않으므로 해석할 수 없으면 경고 로그(원문 포함)만 남기고 NULL 로 둔다.
     */
    public static void convertDateTimes(Map<String, Object> row, List<String> fields) {
        for (String k : fields) {
            Object raw = row.get(k);
            Timestamp ts = toTimestampOrNull(raw);
            if (ts == null && !isBlank(str(raw))) {
                LOG.warn("[TRANSFER] 일시 형식 해석 불가 -> NULL 로 적재 PARTREQ_OID={}, {}={}",
                        row.get(TransferConst.PARTREQ_OID), k, raw);
            }
            row.put(k, ts);
        }
    }

    private static Timestamp truncate(LocalDateTime dt) {
        return Timestamp.valueOf(dt.truncatedTo(ChronoUnit.SECONDS));
    }

    private static int part(Matcher m, int group) {
        return m.group(group) == null ? 0 : Integer.parseInt(m.group(group));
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
