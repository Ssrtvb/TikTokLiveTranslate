package com.ssrtvb.tiktoklivetranslate.caption;

import com.ssrtvb.tiktoklivetranslate.compat.FeatureStatus;
import com.ssrtvb.tiktoklivetranslate.util.Reflect;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Matches room-local mic activity to audio on the same FLV timeline. */
final class LiveCaptionSpeakers {
    // Empty is reserved for a room with no mic data. Null means ambiguous, never join.
    static final String SOLO = "";
    private volatile boolean hasMicData;
    private static final int MAX_DELAY_MS = 2200;
    private final Map<String, String> aliases = new HashMap<>();
    private String owner = "", anchor = "";
    static final class Signal {
        final String id;
        final boolean tentative;
        Signal(String id, boolean tentative) { this.id = id; this.tentative = tentative; }
    }
    private static final Signal OVERLAP = new Signal(null, false);
    private Signal active;
    private final Set<String> unmuted = new HashSet<>();
    private long layoutAt = -1;
    private Signal nativeMic;
    private long nativeSince, nativeAt;
    private final Map<String, Integer> votes = new java.util.LinkedHashMap<>();
    private long updated = -1, lastSignal = -1;
    private int covered, ambiguous, voiced, direct;

    private final Map<String, String> names = new HashMap<>();
    private final Map<String, String> displayIds = new HashMap<>();

    private Map<String, String> windows = java.util.Collections.emptyMap();
    synchronized void windows(Map<String, String> current) {
        windows = current;
        if (!current.isEmpty()) hasMicData = true;
    }

    // This callback has no media timestamp. Use monotonic time only to bound its
    // freshness. A flag can mean "unmuted" on some layouts, so require volume too.
    synchronized boolean nativeActivity(List<?> ids, List<?> talking, List<?> volumes, long now) {
        String only = null;
        int size = ids.size();
        if (size > 0) hasMicData = true;
        if (size > 0 && size <= 32 && size == talking.size() && size == volumes.size()) {
            for (int i = 0; i < size; i++) {
                if (!(volumes.get(i) instanceof Number) || !(talking.get(i) instanceof Boolean)) {
                    only = null;
                    break;
                }
                if (!Boolean.TRUE.equals(talking.get(i)) || ((Number) volumes.get(i)).intValue() <= 0) continue;
                Object key = ids.get(i);
                if (!(key instanceof String) || !validId((String) key) || only != null && !only.equals(key)) {
                    only = null;
                    break;
                }
                only = (String) key;
            }
        }
        if (only == null) {
            nativeMic = null;
            return false;
        }
        if (nativeMic == null || !only.equals(nativeMic.id) || now - nativeAt > 450 || now < nativeAt) {
            nativeMic = new Signal(only, true);
            nativeSince = now;
        }
        nativeAt = now;
        return nativeAt - nativeSince >= 120;
    }

    static boolean validId(String id) {
        return !id.isEmpty() && !id.equals("0") && !id.equals("null") && id.length() <= 128;
    }

    // The audience room carries guest and co-host rosters separately. Both use mic IDs.
    synchronized void roster(Object room) {
        Object host = Reflect.get(room, "owner");
        owner = text(host, "nickName");
        if (owner.isEmpty()) owner = text(host, "displayId");
        Object settings = Reflect.get(room, "multiLiveUserSettings");
        Object apply = Reflect.get(settings, "multiLiveUserApplySettings");
        Object roomLinks = Reflect.get(apply, "roomMultiGuestLinkmicInfo");
        Object guestInfo = Reflect.get(roomLinks, "multiGuestLinkmicInfo");
        Object coHost = Reflect.get(settings, "coHost");
        names.clear();
        displayIds.clear();
        register(Reflect.get(guestInfo, "linkedUsers"), "linkmicIdStr", true);
        register(Reflect.get(coHost, "linkedUsers"), "linkMicIdStr", false);
        Object guests = Reflect.get(coHost, "linkedGuestUsers");
        if (guests instanceof Map<?, ?>) register(((Map<?, ?>) guests).values(), "linkmicIdStr", false);
        if (!names.isEmpty() || !displayIds.isEmpty()) hasMicData = true;
    }

    private void register(Object members, String idField, boolean nested) {
        if (!(members instanceof Iterable<?>)) return;
        for (Object member : (Iterable<?>) members) {
            String id = text(member, idField);
            if (!validId(id)) continue;
            Object user = nested ? Reflect.get(member, "user") : member;
            String name = text(user, "nickName");
            if (!name.isEmpty()) {
                names.put(id, name);
            } else {
                String displayId = text(user, "displayId");
                if (!displayId.isEmpty()) displayIds.put(id, displayId);
            }
        }
    }

    private static String text(Object user, String field) {
        Object value = Reflect.get(user, field);
        return value instanceof String ? ((String) value).trim() : "";
    }

    // FLV AVC / HEVC packets contain length-prefixed NAL units. Inspect only bounded SEI data.
    void video(byte[] data, long timestamp) {
        if (data.length < 11 || data[1] != 1) return;
        int codec = data[0] & 15;
        if (codec != 7 && codec != 12) return;
        for (int pos = 5; pos <= data.length - 5;) {
            int size = (data[pos] & 255) << 24 | (data[pos + 1] & 255) << 16
                    | (data[pos + 2] & 255) << 8 | data[pos + 3] & 255;
            pos += 4;
            if (size < 1 || size > data.length - pos) return;
            int type = codec == 7 ? data[pos] & 31 : data[pos] >> 1 & 63;
            if ((codec == 7 ? type == 6 : type == 39 || type == 40) && size <= 32768) {
                metadata(new String(data, pos, size, StandardCharsets.UTF_8), timestamp);
            }
            pos += size;
        }
    }

    // Read only the known speaker arrays. The surrounding SEI may include binary prefixes or escaped JSON.
    void metadata(String raw, long timestamp) {
        if (!raw.contains("grids") && !raw.contains("infos")) return;
        String text = raw.replace("\\\"", "\"");
        int offset = text.indexOf("\"infos\"");
        boolean infos = offset >= 0;
        if (!infos) offset = text.indexOf("\"grids\"");
        if (offset < 0) return;
        int start = text.indexOf('[', offset);
        int end = text.indexOf(']', Math.max(0, start));
        if (start < 0 || start - offset > 24 || end < 0 || end - start > 16384) return;
        try {
            JSONArray rows = new JSONArray(text.substring(start, end + 1));
            if (rows.length() > 32) return;
            if (rows.length() > 0) hasMicData = true;
            String speaker = null;
            boolean multi = false;
            boolean signal = false, stillPresent = false;
            Set<String> present = infos ? null : new HashSet<>();
            for (int i = 0; i < rows.length(); i++) {
                JSONObject row = rows.getJSONObject(i);
                if (infos ? row.has("talk") || row.has("volume") : row.has("talk_volume")) signal = true;
                if (row.optBoolean("mute_a") || row.optInt("mute_a") == 1) continue;
                String id = row.optString(infos ? "uid" : "uid_str", "");
                if (present != null && validId(id)) present.add(id);
                if (active != null && id.equals(active.id)) stillPresent = true;
                // A talk flag can stay set for an open mic with zero volume.
                // Some streams omit one of the two fields altogether.
                if (infos && row.has("talk") && row.optInt("talk") <= 0) continue;
                int volume = infos ? row.optInt("volume", row.optInt("talk")) : row.optInt("talk_volume");
                if (volume <= 0) continue;
                if (!validId(id)) {
                    multi = true;
                    continue;
                }
                if (speaker != null && !speaker.equals(id)) multi = true;
                speaker = id;
            }
            java.util.regex.Matcher match = ANCHOR.matcher(text);
            if (match.find()) anchor = match.group(1);
            if (present != null) {
                unmuted.clear();
                unmuted.addAll(present);
                layoutAt = timestamp;
            }
            // Layout-only packets neither start nor end speech. They can confirm a mic
            // still exists, or invalidate a guest who left or muted their microphone.
            if (!signal) {
                if (!infos && !stillPresent && active != OVERLAP) active = null;
                else if (stillPresent && timestamp - lastSignal <= 6000) updated = timestamp;
                return;
            }
            active = multi ? OVERLAP : speaker == null ? null : new Signal(speaker, false);
            lastSignal = updated = timestamp;
        } catch (JSONException ignored) {
            // Foreign metadata must never interrupt decoding.
        }
    }

    private static final java.util.regex.Pattern ANCHOR =
            java.util.regex.Pattern.compile("\"anchor_link_mic_id\"\\s*:\\s*\"([\\w.-]{1,128})\"");

    Signal signal(long timestamp, long now) {
        // Silence and overlap in timestamped data also override the UI. Never
        // count the same SEI twice or subtract uptime from a stream timestamp.
        if (updated >= 0 && timestamp < updated - 100) return null;
        if (updated >= 0 && timestamp - updated <= MAX_DELAY_MS && timestamp - lastSignal <= 6000) return active;
        synchronized (this) {
            if (nativeMic == null || nativeAt - nativeSince < 120 || now < nativeAt || now - nativeAt > 450) return null;
            String id = nativeMic.id;
            if (layoutAt >= 0 && timestamp - layoutAt <= 6000) {
                if (timestamp < layoutAt - 100 || !unmuted.contains(id)) return null;
            } else if (!id.equals(anchor) && speakerName(id) == null) return null;
            return nativeMic;
        }
    }

    boolean matches(String key, Signal mic) {
        if (key.equals(SOLO)) return !hasMicData && mic == null;
        return mic != null && !mic.tentative && key.equals(mic.id);
    }

    void vote(Signal mic) {
        voiced++;
        if (mic == OVERLAP) {
            ambiguous++;
            return;
        }
        if (mic == null || votes.size() >= 32) return;
        votes.merge(mic.id, 1, Integer::sum);
        if (!mic.tentative) direct++;
        covered++;
    }

    static final class Attribution {
        final String label;
        final String key;
        Attribution(String label, String key) { this.label = label; this.key = key; }
    }

    synchronized String finish() { return finishAttribution().label; }

    synchronized Attribution finishAttribution() {
        StringBuilder result = new StringBuilder();
        // SEI activity is sparse on some rooms. Keep a cautious tentative label when
        // one mic is consistently observed, but suppress labels when overlap dominates.
        boolean enough = covered >= 8 && covered * 5 >= voiced;
        boolean tentative = enough && direct * 3 < voiced * 2;
        String key = !hasMicData && votes.isEmpty() && ambiguous == 0 ? SOLO : null;
        if (enough && !tentative && ambiguous == 0 && votes.size() == 1) {
            key = votes.keySet().iterator().next();
        }
        if (enough && ambiguous < covered) {
            for (Map.Entry<String, Integer> vote : votes.entrySet()) {
                // Ignore very brief indicator flicker. Preserve both names when the floor changes.
                if (vote.getValue() < 8) continue;
                String label = label(vote.getKey());
                if (label == null) continue;
                if (result.length() > 0) result.append(" · ");
                result.append(label);
            }
            if (tentative && result.length() > 0) result.insert(0, "可能是 ");
        }
        votes.clear();
        covered = ambiguous = voiced = direct = 0;
        return new Attribution(result.length() > 0 ? result.toString() : null, key);
    }

    synchronized boolean isHostLabel(String label) {
        if (label == null) return false;
        String host = owner.isEmpty() ? "主播" : owner;
        return label.equals(host) || label.equals("可能是 " + host);
    }

    private String speakerName(String id) {
        // A PK tile may show only the public account handle, even after the nickname arrives.
        String nickname = names.get(id);
        return nickname != null ? nickname : windows.getOrDefault(id, displayIds.get(id));
    }

    private String label(String id) {
        if (id.equals(anchor)) return owner.isEmpty() ? "主播" : owner;
        String name = speakerName(id);
        if (name != null) {
            FeatureStatus.GUEST.verified();
            return name;
        }
        FeatureStatus.GUEST.problem(FeatureStatus.Evidence.NO_NAME);
        if (aliases.size() < 26) aliases.putIfAbsent(id, "麦位 " + (char) ('A' + aliases.size()));
        return aliases.get(id);
    }

    synchronized void reset() {
        updated = lastSignal = -1;
        layoutAt = -1;
        unmuted.clear();
        nativeMic = null;
        anchor = "";
        active = null;
        votes.clear();
        voiced = covered = ambiguous = direct = 0;
    }
}
