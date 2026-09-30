package com.fengyu.coursewatch;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import fi.iki.elonen.NanoHTTPD;

public class ScheduleWebServer extends NanoHTTPD {

    public static final int DEFAULT_PORT = 8765;

    public interface OnScheduleImportListener {
        void onScheduleImported(ScheduleImporter.ValidationResult result);
    }

    private final Context context;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private OnScheduleImportListener importListener;

    public ScheduleWebServer(Context context) {
        this(context, DEFAULT_PORT);
    }

    public ScheduleWebServer(Context context, int port) {
        super(port);
        this.context = context.getApplicationContext();
    }

    public void setOnScheduleImportListener(OnScheduleImportListener listener) {
        this.importListener = listener;
    }

    @Override
    public Response serve(IHTTPSession session) {
        Method method = session.getMethod();
        String uri = session.getUri();

        // 1. GET / or /index.html -> Upload Page
        if (Method.GET.equals(method) && ("/".equals(uri) || "/index.html".equals(uri))) {
            return newFixedLengthResponse(
                    Response.Status.OK,
                    "text/html; charset=utf-8",
                    buildUploadPage()
            );
        }

        // 2. GET /schedule.md -> Download current schedule from watch
        if (Method.GET.equals(method) && "/schedule.md".equals(uri)) {
            File currentFile = ScheduleFileStore.file(context);
            if (currentFile.exists()) {
                try {
                    FileInputStream fis = new FileInputStream(currentFile);
                    Response resp = newChunkedResponse(Response.Status.OK, "text/markdown; charset=utf-8", fis);
                    resp.addHeader("Content-Disposition", "attachment; filename=\"schedule.md\"");
                    return resp;
                } catch (Exception ignored) {}
            }
            return newFixedLengthResponse(Response.Status.NOT_FOUND, "text/plain", "Schedule file not found");
        }

        // 3. POST /upload -> Handle uploaded schedule file
        if (Method.POST.equals(method) && "/upload".equals(uri)) {
            return handleUpload(session);
        }

        return newFixedLengthResponse(Response.Status.NOT_FOUND, "text/plain", "404 Not Found");
    }

    private Response handleUpload(IHTTPSession session) {
        File tempIncoming = null;
        try {
            Map<String, String> files = new HashMap<>();
            session.parseBody(files);

            String tempPath = files.get("schedule");
            if (tempPath == null) tempPath = files.get("file");
            if (tempPath == null) tempPath = files.get("data");

            String pasted = session.getParms().get("schedule_text");
            if (pasted != null && !pasted.trim().isEmpty()) {
                if (pasted.length() > 1024 * 1024) {
                    return buildResultPage(false, "粘贴的课表超过 1 MB", null);
                }
                tempIncoming = new File(context.getCacheDir(), "upload_text_" + System.currentTimeMillis() + ".md");
                try (FileOutputStream fos = new FileOutputStream(tempIncoming)) {
                    fos.write(pasted.getBytes(StandardCharsets.UTF_8));
                }
                tempPath = tempIncoming.getAbsolutePath();
            }

            if (tempPath == null) {
                // Check if body was provided as raw postData text
                String postData = files.get("postData");
                if (postData != null && !postData.trim().isEmpty()) {
                    tempIncoming = new File(context.getCacheDir(), "upload_raw_" + System.currentTimeMillis() + ".md");
                    try (FileOutputStream fos = new FileOutputStream(tempIncoming)) {
                        fos.write(postData.getBytes(StandardCharsets.UTF_8));
                    }
                    tempPath = tempIncoming.getAbsolutePath();
                }
            }

            if (tempPath == null) {
                return buildResultPage(false, "没有收到课表文件，请先选择 .md 文件后再点击上传。", null);
            }

            File uploadedFile = new File(tempPath);
            if (!uploadedFile.exists() || uploadedFile.length() == 0) {
                return buildResultPage(false, "上传的文件内容为空，请检查后重试。", null);
            }

            // Validate schedule before touching the real schedule.md
            ScheduleImporter.ValidationResult result = ScheduleImporter.validateAndParse(uploadedFile);
            if (!result.isValid) {
                return buildResultPage(false, "课表格式校验未通过：<br><br><span style='color:#f87171'>" + escapeHtml(result.errorMessage) + "</span>", null);
            }

            // Atomically backup and apply
            ScheduleImporter.apply(context, uploadedFile, result);

            // Notify UI on watch
            if (importListener != null) {
                mainHandler.post(() -> importListener.onScheduleImported(result));
            }

            return buildResultPage(true, "课表导入成功！已同步至手表并自动重建课程提醒。", result);

        } catch (Exception e) {
            return buildResultPage(false, "导入过程发生异常：" + escapeHtml(e.getMessage()), null);
        } finally {
            if (tempIncoming != null && tempIncoming.exists()) {
                tempIncoming.delete();
            }
        }
    }

    private String buildUploadPage() {
        int currentCount = CourseStore.load(context).size();
        String currentStart = ScheduleUtils.semesterStart(context).toString();
        int currentReminder = ScheduleUtils.reminderMinutes(context);

        return "<!DOCTYPE html>\n" +
                "<html lang=\"zh-CN\">\n" +
                "<head>\n" +
                "  <meta charset=\"UTF-8\">\n" +
                "  <meta name=\"viewport\" content=\"width=device-width, initial-scale=1.0, maximum-scale=1.0, user-scalable=no\">\n" +
                "  <title>CourseWatch 腕上课表传输</title>\n" +
                "  <style>\n" +
                "    * { box-sizing: border-box; -webkit-tap-highlight-color: transparent; }\n" +
                "    body {\n" +
                "      margin: 0; padding: 24px 16px; min-height: 100vh;\n" +
                "      background: linear-gradient(135deg, #070b14 0%, #0c1424 50%, #050a12 100%);\n" +
                "      color: #e2e8f0; font-family: -apple-system, BlinkMacSystemFont, 'Segoe UI', Roboto, 'PingFang SC', sans-serif;\n" +
                "      display: flex; flex-direction: column; align-items: center; justify-content: center;\n" +
                "    }\n" +
                "    .card {\n" +
                "      width: 100%; max-width: 440px; padding: 28px 24px;\n" +
                "      background: rgba(18, 25, 42, 0.75);\n" +
                "      border: 1px solid rgba(255, 255, 255, 0.12);\n" +
                "      border-radius: 28px;\n" +
                "      box-shadow: 0 20px 50px rgba(0, 0, 0, 0.5), inset 0 1px 0 rgba(255, 255, 255, 0.1);\n" +
                "      backdrop-filter: blur(24px); -webkit-backdrop-filter: blur(24px);\n" +
                "      text-align: center;\n" +
                "    }\n" +
                "    .logo-badge {\n" +
                "      display: inline-flex; align-items: center; justify-content: center;\n" +
                "      width: 58px; height: 58px; border-radius: 20px;\n" +
                "      background: linear-gradient(135deg, #2563eb, #38bdf8);\n" +
                "      box-shadow: 0 8px 24px rgba(37, 99, 235, 0.35);\n" +
                "      margin-bottom: 14px; font-size: 28px;\n" +
                "    }\n" +
                "    h1 { margin: 0 0 6px 0; font-size: 22px; font-weight: 700; color: #ffffff; letter-spacing: -0.3px; }\n" +
                "    .subtitle { margin: 0 0 20px 0; font-size: 13px; color: #94a3b8; }\n" +
                "    .status-bar {\n" +
                "      background: rgba(255, 255, 255, 0.05); border: 1px solid rgba(255, 255, 255, 0.08);\n" +
                "      border-radius: 16px; padding: 12px 14px; margin-bottom: 22px;\n" +
                "      font-size: 12px; color: #cbd5e1; text-align: left; display: flex; justify-content: space-between; align-items: center;\n" +
                "    }\n" +
                "    .status-bar a {\n" +
                "      color: #38bdf8; text-decoration: none; font-weight: 500; padding: 4px 8px;\n" +
                "      background: rgba(56, 189, 248, 0.12); border-radius: 8px; font-size: 11px;\n" +
                "    }\n" +
                "    .drop-zone {\n" +
                "      border: 2px dashed rgba(56, 189, 248, 0.35); border-radius: 20px;\n" +
                "      padding: 26px 16px; background: rgba(56, 189, 248, 0.03);\n" +
                "      cursor: pointer; transition: all 0.2s ease;\n" +
                "      position: relative; margin-bottom: 22px;\n" +
                "    }\n" +
                "    .drop-zone:hover, .drop-zone.dragover {\n" +
                "      border-color: #38bdf8; background: rgba(56, 189, 248, 0.08);\n" +
                "    }\n" +
                "    .drop-zone input[type=file] {\n" +
                "      position: absolute; top: 0; left: 0; width: 100%; height: 100%;\n" +
                "      opacity: 0; cursor: pointer;\n" +
                "    }\n" +
                "    .drop-icon { font-size: 32px; margin-bottom: 8px; }\n" +
                "    .drop-title { font-size: 14px; font-weight: 600; color: #f1f5f9; margin-bottom: 4px; }\n" +
                "    .drop-desc { font-size: 12px; color: #64748b; }\n" +
                "    .file-chosen {\n" +
                "      display: none; font-size: 13px; font-weight: 600; color: #38bdf8;\n" +
                "      margin-top: 10px; word-break: break-all;\n" +
                "    }\n" +
                "    .btn-submit {\n" +
                "      width: 100%; border: none; border-radius: 18px;\n" +
                "      padding: 15px; font-size: 15px; font-weight: 600;\n" +
                "      background: linear-gradient(135deg, #2563eb 0%, #1d4ed8 100%);\n" +
                "      color: white; cursor: pointer;\n" +
                "      box-shadow: 0 10px 25px rgba(37, 99, 235, 0.35);\n" +
                "      transition: all 0.2s;\n" +
                "    }\n" +
                "    .btn-submit:active { transform: scale(0.98); opacity: 0.9; }\n" +
                "    .tips {\n" +
                "      margin-top: 20px; font-size: 11px; color: #64748b; line-height: 1.6; text-align: left;\n" +
                "      background: rgba(0, 0, 0, 0.2); padding: 12px 14px; border-radius: 14px;\n" +
                "    }\n" +
                "  </style>\n" +
                "</head>\n" +
                "<body>\n" +
                "  <div class=\"card\">\n" +
                "    <div class=\"logo-badge\">⌚</div>\n" +
                "    <h1>CourseWatch</h1>\n" +
                "    <p class=\"subtitle\">OPPO Watch 2 局域网课表传输</p>\n" +
                "    <div class=\"status-bar\">\n" +
                "      <div>\n" +
                "        <span style=\"color:#4ade80;\">● </span>手表在线\n" +
                "        <span style=\"color:#64748b; margin-left:6px;\">已载入 " + currentCount + " 门课</span>\n" +
                "      </div>\n" +
                "      <a href=\"/schedule.md\">导出当前课表</a>\n" +
                "    </div>\n" +
                "    <form id=\"uploadForm\" method=\"POST\" action=\"/upload\" enctype=\"multipart/form-data\">\n" +
                "      <div class=\"drop-zone\" id=\"dropZone\">\n" +
                "        <input type=\"file\" name=\"schedule\" id=\"fileInput\" accept=\".md,.json,.txt\" onchange=\"onFileSelected(this)\">\n" +
                "        <div class=\"drop-icon\">📄</div>\n" +
                "        <div class=\"drop-title\" id=\"dropTitle\">点击选择 或 拖曳课表文件到此处</div>\n" +
                "        <div class=\"drop-desc\">支持 .md Markdown 表格 或 .json 课表</div>\n" +
                "        <div class=\"file-chosen\" id=\"fileChosen\"></div>\n" +
                "      </div>\n" +
                "      <textarea name=\"schedule_text\" id=\"scheduleText\" placeholder=\"也可直接粘贴 Markdown 或 JSON 课表\" style=\"width:100%;min-height:92px;margin:14px 0;padding:12px;border:1px solid #334155;border-radius:12px;background:#0f172a;color:#e2e8f0;\"></textarea>\n" +
                "      <button type=\"submit\" class=\"btn-submit\" id=\"btnSubmit\">🚀 立即导入到手表</button>\n" +
                "    </form>\n" +
                "    <div class=\"tips\">\n" +
                "      • 课表将安全保存于手表私有存储，旧课表会自动备份为 <code>schedule.backup.md</code>。<br>\n" +
                "      • 导入后手表端将自动重新计算周次并重置课前振动提醒。<br>\n" +
                "      • 传输完成后可在手表界面点击「关闭」结束接收模式。\n" +
                "    </div>\n" +
                "  </div>\n" +
                "  <script>\n" +
                "    function onFileSelected(input) {\n" +
                "      if (input.files && input.files[0]) {\n" +
                "        var f = input.files[0];\n" +
                "        document.getElementById('dropTitle').innerText = '已选择课表文件';\n" +
                "        var fc = document.getElementById('fileChosen');\n" +
                "        fc.style.display = 'block';\n" +
                "        fc.innerText = '📎 ' + f.name + ' (' + (f.size / 1024).toFixed(1) + ' KB)';\n" +
                "      }\n" +
                "    }\n" +
                "    document.getElementById('uploadForm').onsubmit = function() {\n" +
                "      if (!document.getElementById('fileInput').value && !document.getElementById('scheduleText').value.trim()) { alert('请选择课表文件或粘贴课表内容'); return false; }\n" +
                "      var btn = document.getElementById('btnSubmit');\n" +
                "      btn.innerText = '⏳ 正在校验并传输至手表...';\n" +
                "      btn.style.opacity = '0.7';\n" +
                "    };\n" +
                "  </script>\n" +
                "</body>\n" +
                "</html>";
    }

    private Response buildResultPage(boolean success, String message, ScheduleImporter.ValidationResult result) {
        StringBuilder courseListHtml = new StringBuilder();
        if (success && result != null && result.courses != null) {
            courseListHtml.append("<div style='text-align:left; max-height:160px; overflow-y:auto; margin:16px 0; padding:10px 14px; background:rgba(0,0,0,0.25); border-radius:14px; font-size:12px; color:#94a3b8;'>");
            courseListHtml.append("<div style='font-weight:600; color:#cbd5e1; margin-bottom:6px;'>课程清单预览 (前 8 门)：</div>");
            List<Course> list = result.courses;
            int limit = Math.min(8, list.size());
            for (int i = 0; i < limit; i++) {
                Course c = list.get(i);
                courseListHtml.append("<div style='margin-bottom:4px;'>")
                        .append("• <b>").append(escapeHtml(c.name)).append("</b> · ")
                        .append("周").append(ScheduleUtils.weekdayName(c.weekday)).append(" ")
                        .append(c.startTime).append("-").append(c.endTime).append(" · ")
                        .append(escapeHtml(c.room))
                        .append("</div>");
            }
            if (list.size() > limit) {
                courseListHtml.append("<div style='color:#64748b; font-style:italic;'>... 及其余 ").append(list.size() - limit).append(" 门课程</div>");
            }
            courseListHtml.append("</div>");
        }

        String page = "<!DOCTYPE html>\n" +
                "<html lang=\"zh-CN\">\n" +
                "<head>\n" +
                "  <meta charset=\"UTF-8\">\n" +
                "  <meta name=\"viewport\" content=\"width=device-width, initial-scale=1.0, maximum-scale=1.0, user-scalable=no\">\n" +
                "  <title>" + (success ? "导入成功" : "导入失败") + " - CourseWatch</title>\n" +
                "  <style>\n" +
                "    * { box-sizing: border-box; }\n" +
                "    body {\n" +
                "      margin: 0; padding: 24px 16px; min-height: 100vh;\n" +
                "      background: #080d1a; color: #e2e8f0;\n" +
                "      font-family: -apple-system, BlinkMacSystemFont, 'Segoe UI', Roboto, sans-serif;\n" +
                "      display: flex; align-items: center; justify-content: center;\n" +
                "    }\n" +
                "    .card {\n" +
                "      width: 100%; max-width: 440px; padding: 32px 24px;\n" +
                "      background: rgba(18, 25, 42, 0.85); border: 1px solid rgba(255,255,255,0.12);\n" +
                "      border-radius: 28px; text-align: center; backdrop-filter: blur(24px);\n" +
                "      box-shadow: 0 20px 50px rgba(0,0,0,0.5);\n" +
                "    }\n" +
                "    .icon-badge {\n" +
                "      width: 64px; height: 64px; margin: 0 auto 16px;\n" +
                "      border-radius: 22px; display: flex; align-items: center; justify-content: center;\n" +
                "      font-size: 32px;\n" +
                "      background: " + (success ? "linear-gradient(135deg, #059669, #10b981)" : "linear-gradient(135deg, #dc2626, #f87171)") + ";\n" +
                "      box-shadow: 0 10px 25px " + (success ? "rgba(16, 185, 129, 0.35)" : "rgba(239, 68, 68, 0.35)") + ";\n" +
                "    }\n" +
                "    h2 { margin: 0 0 12px; font-size: 20px; font-weight: 700; color: #fff; }\n" +
                "    .msg { font-size: 14px; color: #94a3b8; line-height: 1.6; margin-bottom: 20px; word-break: break-word; }\n" +
                "    .btn-back {\n" +
                "      display: inline-block; width: 100%; border: none; border-radius: 18px;\n" +
                "      padding: 14px; font-size: 15px; font-weight: 600;\n" +
                "      background: rgba(255, 255, 255, 0.12); color: white; text-decoration: none;\n" +
                "      transition: background 0.2s;\n" +
                "    }\n" +
                "    .btn-back:hover { background: rgba(255, 255, 255, 0.2); }\n" +
                "  </style>\n" +
                "</head>\n" +
                "<body>\n" +
                "  <div class=\"card\">\n" +
                "    <div class=\"icon-badge\">" + (success ? "✓" : "✕") + "</div>\n" +
                "    <h2>" + (success ? "课表导入成功" : "导入未完成") + "</h2>\n" +
                "    <div class=\"msg\">" + message + "</div>\n" +
                courseListHtml.toString() +
                "    <a href=\"/\" class=\"btn-back\">返回上传页面</a>\n" +
                "  </div>\n" +
                "</body>\n" +
                "</html>";

        return newFixedLengthResponse(
                success ? Response.Status.OK : Response.Status.BAD_REQUEST,
                "text/html; charset=utf-8",
                page
        );
    }

    private static String escapeHtml(String value) {
        if (value == null) return "";
        return value.replace("&", "&amp;").replace("<", "&lt;")
                .replace(">", "&gt;").replace("\"", "&quot;").replace("'", "&#39;");
    }
}
