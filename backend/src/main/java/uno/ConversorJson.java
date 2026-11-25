package uno;

import java.lang.reflect.RecordComponent;
import java.util.*;

/**
 * converte os objetos da api em texto json, sem usar bibliotecas externas.
 * a entrada de dados não usa json, e sim formulário url-encoded.
 */

final class ConversorJson {

    // classe só com métodos estáticos, então ninguém precisa criá-la
    private ConversorJson() {}

    // transforma um valor qualquer em json (texto, número, booleano, lista, mapa ou record)
    static String write(Object value) {
        // ausência de valor vira null
        if (value == null) {
            return "null";
        }

        // texto vai entre aspas, com os caracteres especiais protegidos
        if (value instanceof String string) {
            return quote(string);
        }

        // números e booleanos são escritos do jeito que são
        if (value instanceof Number || value instanceof Boolean) {
            return value.toString();
        }

        // lista vira [a,b,c], convertendo cada item
        if (value instanceof List<?> list) {
            List<String> items = new ArrayList<>();
            for (Object item : list) {
                items.add(write(item));
            }
            return "[" + String.join(",", items) + "]";
        }

        // mapa vira {"chave":valor,...}
        if (value instanceof Map<?, ?> map) {
            List<String> fields = new ArrayList<>();
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                String key = quote(entry.getKey().toString());
                fields.add(key + ":" + write(entry.getValue()));
            }
            return "{" + String.join(",", fields) + "}";
        }

        // record vira objeto json usando o nome de cada campo
        if (value.getClass().isRecord()) {
            List<String> fields = new ArrayList<>();

            try {
                for (RecordComponent component : value.getClass().getRecordComponents()) {
                    // chama o método de leitura do campo para pegar o valor
                    Object fieldValue = component.getAccessor().invoke(value);
                    fields.add(quote(component.getName()) + ":" + write(fieldValue));
                }
            } catch (ReflectiveOperationException e) {
                throw new IllegalStateException("Não foi possível serializar a resposta.", e);
            }

            return "{" + String.join(",", fields) + "}";
        }

        throw new IllegalArgumentException("Tipo não suportado.");
    }

    // coloca o texto entre aspas e protege os caracteres que quebrariam o json
    private static String quote(String value) {
        StringBuilder out = new StringBuilder("\"");

        for (char c : value.toCharArray()) {
            switch (c) {
                case '"' -> out.append("\\\"");     // aspas viram \"
                case '\\' -> out.append("\\\\");    // barra invertida vira \\
                case '\n' -> out.append("\\n");     // quebra de linha
                case '\r' -> out.append("\\r");     // retorno de carro
                case '\t' -> out.append("\\t");     // tabulação
                default -> {
                    boolean isControl = (c < 32);

                    if (isControl) {
                        // demais caracteres de controle viram um código unicode de quatro dígitos em hexadecimal
                        out.append(String.format("\\u%04x", (int) c));
                    } else {
                        out.append(c);
                    }
                }
            }
        }

        out.append('"');
        return out.toString();
    }
}
