package com.air4life.gymapp;

import org.json.JSONObject;

record MachineProfile(String id, String name, String seat, String stops, String note) {
    static MachineProfile fromJson(JSONObject row) {
        return new MachineProfile(row.optString("id"), row.optString("name"), row.optString("seat"),
                row.optString("stops"), row.optString("note"));
    }

    JSONObject toJson() {
        return LocalStore.json("id", id, "name", name, "seat", seat, "stops", stops, "note", note);
    }

    String settings() {
        java.util.List<String> details = new java.util.ArrayList<>();
        if (!seat.isEmpty()) details.add("Сиденье " + seat);
        if (!stops.isEmpty()) details.add("Упоры " + stops);
        if (!note.isEmpty()) details.add(note);
        return String.join(" · ", details);
    }
}
