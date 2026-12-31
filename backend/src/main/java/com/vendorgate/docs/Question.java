package com.vendorgate.docs;

import java.net.http.HttpRequest.BodyPublisher;
import java.net.http.HttpRequest.BodyPublishers;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.stream.IntStream;
import tools.jackson.databind.json.JsonMapper;

/**
 * A question with its pictures, ready to be sent to one model or to several. The pictures are heavy: four pages full of
 * scanner noise are 13 MB. So there is one set of them for all models, and they are only turned into letters on the way.
 * Written into the JSON before, they would take five times as much, and that for every model.
 */
final class Question {
    /** Bytes that are turned into letters at a time. It can be divided by three, so all pieces together are the same as in one go. */
    private static final int PIECE = 3 << 12;

    private final JsonMapper json;
    /** The JSON before, between and after the pictures. Only the name of the model is still missing at its start. */
    private final List<String> texts = new ArrayList<>();
    private final List<byte[]> pictures = new CopyOnWriteArrayList<>();

    /** @param all as it is to be sent. The pictures are the "data" of the parts under "input" */
    Question(Map<String, Object> all, JsonMapper json) {
        this.json = json;
        Map<String, Object> rest = new LinkedHashMap<>(all);
        List<?> input = (List<?>) rest.remove("input");
        rest.remove("model");
        StringBuilder text = new StringBuilder(",").append(inside(rest));
        String before = ",\"input\":[{";
        for (Object part : input) {
            Map<Object, Object> words = new LinkedHashMap<>((Map<?, ?>) part);
            byte[] picture = (byte[]) words.remove("data");
            text.append(before).append(inside(words));
            before = ",{";
            if (picture != null) {
                texts.add(text.append(",\"data\":\"").toString());
                pictures.add(picture);
                text = new StringBuilder("\"");
            }
            text.append('}');
        }
        texts.add(text.append("]}").toString());
    }

    /** As JSON, but without the brackets around it. */
    private String inside(Map<?, ?> all) {
        String text = json.writeValueAsString(all);
        return text.substring(1, text.length() - 1);
    }

    /** @param moved is told whenever another piece of a picture goes out. On a slow line that can take half a minute */
    BodyPublisher to(String model, Runnable moved) {
        List<BodyPublisher> out = new ArrayList<>();
        out.add(BodyPublishers.ofString("{\"model\":" + json.writeValueAsString(model)));
        for (int i = 0; i < texts.size(); i++) {
            out.add(BodyPublishers.ofString(texts.get(i)));
            if (i < pictures.size()) out.add(letters(i, moved));
        }
        return BodyPublishers.concat(out.toArray(BodyPublisher[]::new));
    }

    private BodyPublisher letters(int picture, Runnable moved) {
        int size = pictures.get(picture).length;
        Iterable<byte[]> pieces = () -> IntStream.iterate(0, from -> from < size, from -> from + PIECE).mapToObj(from -> {
            moved.run();
            return Base64.getEncoder().encode(Arrays.copyOfRange(pictures.get(picture), from, Math.min(size, from + PIECE)));
        }).iterator();
        return BodyPublishers.fromPublisher(BodyPublishers.ofByteArrays(pieces), (size + 2) / 3 * 4L);
    }

    /** How much memory the pictures take, in MB. */
    int size() {
        return 1 + (int) (pictures.stream().mapToLong(p -> p.length).sum() >> 20);
    }

    /**
     * Takes the pictures out when all answers are there. The web client of Java remembers the first request of a connection
     * for as long as that connection is open, and on a busy day this can be hours.
     */
    void forget() {
        pictures.clear();
    }
}
