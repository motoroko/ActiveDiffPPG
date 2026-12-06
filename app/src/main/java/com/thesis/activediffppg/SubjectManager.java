package com.thesis.activediffppg;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * SubjectManager - Pengelola repositori profil subjek terdaftar berbasis SharedPreferences & JSON.
 */
public class SubjectManager {
    private static final String PREF_NAME = "ActiveDiffSubjects";
    private static final String KEY_SUBJECTS_JSON = "registered_subjects_json";
    private static final String KEY_ACTIVE_SUBJECT_ID = "active_subject_id";

    private static SubjectManager instance;
    private final SharedPreferences prefs;
    private final List<SubjectProfile> subjectList = new ArrayList<>();

    private SubjectManager(Context context) {
        this.prefs = context.getApplicationContext().getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
        loadSubjects();
    }

    public static synchronized SubjectManager getInstance(Context context) {
        if (instance == null) {
            instance = new SubjectManager(context);
        }
        return instance;
    }

    private void loadSubjects() {
        subjectList.clear();
        String jsonStr = prefs.getString(KEY_SUBJECTS_JSON, null);
        if (jsonStr != null && !jsonStr.trim().isEmpty()) {
            try {
                JSONArray arr = new JSONArray(jsonStr);
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject obj = arr.getJSONObject(i);
                    SubjectProfile p = SubjectProfile.fromJson(obj);
                    if (p != null) {
                        subjectList.add(p);
                    }
                }
            } catch (Exception ignored) {}
        }

        // Jangan lakukan auto-create default subjek agar alur onboarding aplikasi berjalan murni
        sortSubjects();
    }

    public boolean hasSubjects() {
        loadSubjects();
        return !subjectList.isEmpty();
    }

    private void sortSubjects() {
        Collections.sort(subjectList, (a, b) -> a.id.compareToIgnoreCase(b.id));
    }

    private void saveToPrefs() {
        JSONArray arr = new JSONArray();
        for (SubjectProfile p : subjectList) {
            arr.put(p.toJson());
        }
        prefs.edit().putString(KEY_SUBJECTS_JSON, arr.toString()).apply();
    }

    public List<SubjectProfile> getAllSubjects() {
        loadSubjects();
        return new ArrayList<>(subjectList);
    }

    public SubjectProfile getSubjectById(String id) {
        if (id == null) return null;
        String cleanId = id.trim();
        for (SubjectProfile p : subjectList) {
            if (p.id.equalsIgnoreCase(cleanId)) {
                return p;
            }
        }
        return null;
    }

    public String getActiveSubjectId() {
        String activeId = prefs.getString(KEY_ACTIVE_SUBJECT_ID, null);
        if (activeId != null && getSubjectById(activeId) != null) {
            return activeId;
        }
        if (!subjectList.isEmpty()) {
            return subjectList.get(0).id;
        }
        return "";
    }

    public void setActiveSubjectId(String id) {
        if (id != null && !id.trim().isEmpty()) {
            prefs.edit().putString(KEY_ACTIVE_SUBJECT_ID, id.trim().toUpperCase(Locale.US)).apply();
        }
    }

    public SubjectProfile getActiveSubject() {
        String activeId = getActiveSubjectId();
        SubjectProfile p = getSubjectById(activeId);
        if (p != null) return p;
        if (!subjectList.isEmpty()) return subjectList.get(0);
        return null;
    }

    public boolean saveSubject(SubjectProfile profile) {
        if (profile == null || profile.id == null || profile.id.trim().isEmpty()) {
            return false;
        }
        profile.id = profile.id.trim().toUpperCase(Locale.US);

        int existingIndex = -1;
        for (int i = 0; i < subjectList.size(); i++) {
            if (subjectList.get(i).id.equalsIgnoreCase(profile.id)) {
                existingIndex = i;
                break;
            }
        }

        if (existingIndex >= 0) {
            subjectList.set(existingIndex, profile);
        } else {
            subjectList.add(profile);
        }

        sortSubjects();
        saveToPrefs();
        setActiveSubjectId(profile.id);
        return true;
    }

    public void updateSubjectBaseline(String id, double sbp, double dbp) {
        if (id == null) return;
        SubjectProfile p = getSubjectById(id);
        if (p != null) {
            p.updateBaseline(sbp, dbp);
            saveToPrefs();
        }
    }

    public boolean deleteSubject(String id) {
        if (id == null) return false;
        String cleanId = id.trim();
        int targetIndex = -1;
        for (int i = 0; i < subjectList.size(); i++) {
            if (subjectList.get(i).id.equalsIgnoreCase(cleanId)) {
                targetIndex = i;
                break;
            }
        }

        if (targetIndex >= 0) {
            subjectList.remove(targetIndex);
            saveToPrefs();
            if (cleanId.equalsIgnoreCase(getActiveSubjectId())) {
                setActiveSubjectId(!subjectList.isEmpty() ? subjectList.get(0).id : "");
            }
            return true;
        }
        return false;
    }

    public String generateNextSubjectId() {
        int maxNum = 0;
        for (SubjectProfile p : subjectList) {
            String idStr = p.id.toUpperCase(Locale.US);
            if (idStr.startsWith("S")) {
                try {
                    int num = Integer.parseInt(idStr.substring(1));
                    if (num > maxNum) maxNum = num;
                } catch (Exception ignored) {}
            }
        }
        return String.format(Locale.US, "S%02d", maxNum + 1);
    }
}
