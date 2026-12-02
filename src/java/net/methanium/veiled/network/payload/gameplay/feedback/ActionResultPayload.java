package net.methanium.veiled.network.payload.gameplay.feedback;

import net.methanium.veiled.network.*;
import net.methanium.veiled.network.codec.cartography.*;
import net.methanium.veiled.network.codec.common.*;
import net.methanium.veiled.network.codec.gameplay.*;
import net.methanium.veiled.network.codec.reference.*;
import net.methanium.veiled.network.codec.setup.*;
import net.methanium.veiled.network.payload.gameplay.action.*;
import net.methanium.veiled.network.payload.gameplay.feedback.*;
import net.methanium.veiled.network.payload.gameplay.meeting.*;
import net.methanium.veiled.network.payload.gameplay.shop.*;
import net.methanium.veiled.network.payload.gameplay.spatial.*;
import net.methanium.veiled.network.payload.setup.map.*;
import net.methanium.veiled.network.payload.setup.room.*;
import net.methanium.veiled.network.payload.setup.roster.*;
import net.methanium.veiled.network.payload.setup.settings.*;
import net.methanium.veiled.network.payload.setup.snapshot.*;
import net.methanium.veiled.network.projection.gameplay.*;
import net.methanium.veiled.network.projection.reference.*;
import net.methanium.veiled.network.receiver.documents.*;
import net.methanium.veiled.network.receiver.gameplay.*;
import net.methanium.veiled.network.receiver.inventory.*;
import net.methanium.veiled.network.receiver.mapeditor.*;
import net.methanium.veiled.network.receiver.photography.*;
import net.methanium.veiled.network.receiver.setup.*;
import net.methanium.veiled.network.receiver.spatial.*;


import java.util.ArrayList;
import java.util.List;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.map.validation.IssueLocation;
import net.methanium.veiled.network.codec.common.TranslationArgumentsCodec;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record ActionResultPayload(String action, boolean success, String operationKey, List<String> operationArguments,
        String messageKey, List<String> arguments, List<DiagnosticIssuePayload> details) implements CustomPacketPayload {
    public static final int MAX_ISSUES = 64;
    public static final int MAX_DETAIL_CHARACTERS = 16_000;
    public ActionResultPayload {
        operationArguments = boundedArguments(operationArguments);
        arguments = boundedArguments(arguments);
        int characters = 0;
        var limited = new ArrayList<DiagnosticIssuePayload>();
        for (var issue : details) {
            int size = issue.translationKey().length() + issue.path().length()
                + issue.arguments().stream().mapToInt(String::length).sum();
            if (limited.size() == MAX_ISSUES || characters + size > MAX_DETAIL_CHARACTERS
                    || issue.translationKey().length() > 256 || issue.path().length() > 2048
                    || issue.arguments().size() > 64 || issue.arguments().stream().anyMatch(value -> value.length() > 2048)) break;
            limited.add(issue);
            characters += size;
        }
        if (limited.size() < details.size()) {
            if (limited.size() == MAX_ISSUES) limited.removeLast();
            limited.add(new DiagnosticIssuePayload("error.veiled.diagnostics.truncated",
                List.of(Integer.toString(details.size() - limited.size())), "", null));
        }
        details = List.copyOf(limited);
    }

    private static List<String> boundedArguments(List<String> arguments) {
        return arguments.stream().limit(64).map(value -> value.length() <= 2048 ? value : value.substring(0, 2045) + "...").toList();
    }

    public static final Type<ActionResultPayload> TYPE = new Type<>(Veiled.id("action_result"));
    public static final StreamCodec<RegistryFriendlyByteBuf, ActionResultPayload> CODEC = StreamCodec.of(
        (buffer, value) -> {
            buffer.writeUtf(value.action(), 256);
            buffer.writeBoolean(value.success());
            buffer.writeUtf(value.operationKey(), 256);
            TranslationArgumentsCodec.write(buffer, value.operationArguments());
            buffer.writeUtf(value.messageKey(), 256);
            TranslationArgumentsCodec.write(buffer, value.arguments());
            buffer.writeVarInt(value.details().size());
            for (var issue : value.details()) {
                buffer.writeUtf(issue.translationKey(), 256);
                TranslationArgumentsCodec.write(buffer, issue.arguments());
                buffer.writeUtf(issue.path(), 2048);
                net.methanium.veiled.network.codec.common.IssueLocationCodec.write(buffer, issue.location());
            }
        }, buffer -> {
            String action = buffer.readUtf(256);
            boolean success = buffer.readBoolean();
            String operation = buffer.readUtf(256);
            var operationArguments = TranslationArgumentsCodec.read(buffer);
            String message = buffer.readUtf(256);
            var arguments = TranslationArgumentsCodec.read(buffer);
            int size = buffer.readVarInt();
            if (size < 0 || size > MAX_ISSUES) throw new IllegalArgumentException("Invalid diagnostic issue count");
            var details = new ArrayList<DiagnosticIssuePayload>(size);
            int characters = 0;
            for (int i = 0; i < size; i++) {
                String key = buffer.readUtf(256);
                var args = TranslationArgumentsCodec.read(buffer);
                String path = buffer.readUtf(2048);
                characters += key.length() + path.length() + args.stream().mapToInt(String::length).sum();
                if (characters > MAX_DETAIL_CHARACTERS + 256) throw new IllegalArgumentException("Diagnostic text budget exceeded");
                IssueLocation location = net.methanium.veiled.network.codec.common.IssueLocationCodec.read(buffer);
                details.add(new DiagnosticIssuePayload(key, args, path, location));
            }
            return new ActionResultPayload(action, success, operation, operationArguments, message, arguments, details);
        });

    @Override
    public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
