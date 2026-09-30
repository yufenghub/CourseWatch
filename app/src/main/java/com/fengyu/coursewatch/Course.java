package com.fengyu.coursewatch;

import org.json.JSONException;
import org.json.JSONObject;

public class Course {
    public int id;
    public String name;
    public String room;
    public String teacher = "";
    public int weekday; // 1=Mon ... 7=Sun
    public String startTime; // HH:mm
    public String endTime;   // HH:mm
    public String weeks;     // e.g. 1-16,18,20

    public Course() {}

    public JSONObject toJson() throws JSONException {
        JSONObject obj = new JSONObject();
        obj.put("id", id);
        obj.put("name", name);
        obj.put("room", room);
        obj.put("teacher", teacher != null ? teacher : "");
        obj.put("weekday", weekday);
        obj.put("startTime", startTime);
        obj.put("endTime", endTime);
        obj.put("weeks", weeks);
        return obj;
    }

    public static Course fromJson(JSONObject obj) throws JSONException {
        Course c = new Course();
        c.id = obj.getInt("id");
        c.name = obj.optString("name", "");
        c.room = obj.optString("room", "");
        c.teacher = obj.optString("teacher", "");
        c.weekday = obj.optInt("weekday", 1);
        c.startTime = obj.optString("startTime", "08:00");
        c.endTime = obj.optString("endTime", "09:35");
        c.weeks = obj.optString("weeks", "1-20");
        return c;
    }
}
