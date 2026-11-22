package uno;

import java.lang.reflect.RecordComponent;
import java.util.*;

/** Escrita dos DTOs da API. A entrada usa formulário URL-encoded. */
final class ConversorJson {
    private ConversorJson() {}

    static String write(Object value) {
        if (value == null) return "null";
        if (value instanceof String string) return quote(string);
        if (value instanceof Number || value instanceof Boolean) return value.toString();
        if (value instanceof List<?> list) {
            return "[" + String.join(",", list.stream().map(ConversorJson::write).toList()) + "]";
        }
        if (value instanceof Map<?, ?> map) {
            List<String> fields = new ArrayList<>();
            map.forEach((key, item) -> fields.add(quote(key.toString()) + ":" + write(item)));
            return "{" + String.join(",", fields) + "}";
        }
        if (value.getClass().isRecord()) {
            List<String> fields = new ArrayList<>();
            try {
                for (RecordComponent field : value.getClass().getRecordComponents()) {
                    fields.add(quote(field.getName()) + ":" + write(field.getAccessor().invoke(value)));
                }
            } catch (ReflectiveOperationException e) {
                throw new IllegalStateException("Não foi possível serializar a resposta.", e);
            }
            return "{" + String.join(",", fields) + "}";
        }
        throw new IllegalArgumentException("Tipo não suportado.");
    }

    private static String quote(String value) {
        StringBuilder out = new StringBuilder("\"");
        for (char c : value.toCharArray()) {
            switch (c) {
                case '"' -> out.append("\\\"");
                case '\\' -> out.append("\\\\");
                case '\n' -> out.append("\\n");
                case '\r' -> out.append("\\r");
                case '\t' -> out.append("\\t");
                default -> {
                    if (c < 32) out.append(String.format("\\u%04x", (int) c));
                    else out.append(c);
                }
            }
        }
        return out.append('"').toString();
    }
}
