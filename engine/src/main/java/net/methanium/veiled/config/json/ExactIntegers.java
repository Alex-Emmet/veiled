package net.methanium.veiled.config.json;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonParseException;
import com.google.gson.TypeAdapter;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import com.google.gson.stream.JsonWriter;
import java.io.IOException;
import java.math.BigDecimal;
import java.util.function.Function;

public final class ExactIntegers {
    private ExactIntegers() {}

    public static GsonBuilder configure(GsonBuilder builder) {
        var longs = adapter(value -> new BigDecimal(value).longValueExact());
        var integers = adapter(value -> new BigDecimal(value).intValueExact());
        return builder.registerTypeAdapter(long.class, longs).registerTypeAdapter(Long.class, longs)
            .registerTypeAdapter(int.class, integers).registerTypeAdapter(Integer.class, integers);
    }

    private static <N extends Number> TypeAdapter<N> adapter(Function<String, N> parse) {
        return new TypeAdapter<N>() {
            @Override public void write(JsonWriter out, N value) throws IOException { out.value(value); }

            @Override public N read(JsonReader in) throws IOException {
                if (in.peek() != JsonToken.NUMBER) throw new JsonParseException("Expected an integer at " + in.getPath());
                String value = in.nextString();
                try { return parse.apply(value); }
                catch (ArithmeticException | NumberFormatException invalid) {
                    throw new JsonParseException("Integer is fractional or out of range at " + in.getPath(), invalid);
                }
            }
        }.nullSafe();
    }
}
