package net.methanium.veiled.server.recap;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.TypeAdapter;
import com.google.gson.TypeAdapterFactory;
import com.google.gson.reflect.TypeToken;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonWriter;
import java.io.IOException;
import net.methanium.veiled.game.history.HistoryFact;
import net.methanium.veiled.game.knowledge.information.domain.InformationCandidateSet;

final class ArchiveFactCodec {
    private static final String GAME_PACKAGE = "net.methanium.veiled.game.";
    static final Gson VALUES = new GsonBuilder()
        .disableJdkUnsafe()
        .enableComplexMapKeySerialization()
        .registerTypeAdapterFactory(new Variants())
        .registerTypeAdapter(InformationCandidateSet.class, new TypeAdapter<InformationCandidateSet>() {
            @Override
            public void write(JsonWriter out, InformationCandidateSet value) throws IOException {
                VALUES.getAdapter(InformationCandidateSet.Source.class).write(out, value.archiveSource());
            }

            @Override
            public InformationCandidateSet read(JsonReader in) throws IOException {
                return new InformationCandidateSet(VALUES.getAdapter(InformationCandidateSet.Source.class).read(in));
            }
        }.nullSafe())
        .create();

    private ArchiveFactCodec() {}

    static String kind(HistoryFact fact) {
        return kind(fact.getClass());
    }

    static HistoryFact decode(String kind, String body) throws IOException {
        return VALUES.fromJson(body, type(HistoryFact.class, kind));
    }

    private static String kind(Class<?> type) {
        if (!type.isRecord() || !type.getName().startsWith(GAME_PACKAGE)) {
            throw new IllegalArgumentException("Unsupported archive record " + type.getName());
        }
        return type.getName().substring(GAME_PACKAGE.length());
    }

    private static <T> Class<? extends T> type(Class<T> base, String kind) throws IOException {
        try {
            var type = Class.forName(GAME_PACKAGE + kind, false, ArchiveFactCodec.class.getClassLoader());
            if (type.isRecord() && base.isAssignableFrom(type)) return type.asSubclass(base);
        } catch (ClassNotFoundException failure) {
            throw new IOException("Unknown archive record " + kind, failure);
        }
        throw new IOException("Invalid archive record " + kind);
    }

    private static final class Variants implements TypeAdapterFactory {
        @Override
        @SuppressWarnings("unchecked")
        public <T> TypeAdapter<T> create(Gson gson, TypeToken<T> token) {
            var base = (Class<T>) token.getRawType();
            if (!base.isInterface() || !base.isSealed() || !base.getName().startsWith(GAME_PACKAGE)) return null;

            return new TypeAdapter<T>() {
                @Override
                @SuppressWarnings("unchecked")
                public void write(JsonWriter out, T value) throws IOException {
                    out.beginArray();
                    out.value(kind(value.getClass()));
                    gson.getAdapter((Class<T>) value.getClass()).write(out, value);
                    out.endArray();
                }

                @Override
                public T read(JsonReader in) throws IOException {
                    in.beginArray();
                    var value = gson.getAdapter(type(base, in.nextString())).read(in);
                    in.endArray();
                    return value;
                }
            }.nullSafe();
        }
    }
}
