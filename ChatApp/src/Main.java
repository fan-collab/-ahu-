// === File: src/Main.java ===
package src;

import org.json.JSONArray;
import org.json.JSONObject;

import javax.swing.*;
import javax.swing.text.*;
import java.awt.*;
import java.awt.event.*;
import java.io.*;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Properties;

public class Main {
    public static void main(String[] args) {
        try {
            UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName());
        } catch (Exception ignored) {}

        SwingUtilities.invokeLater(() -> {
            ChatWindow window = new ChatWindow();
            window.setVisible(true);
        });
    }
}

// === File: src/ConfigLoader.java ===
class ConfigLoader {
    private final Properties props = new Properties();

    ConfigLoader() {
        String envKey = System.getenv("DEEPSEEK_API_KEY");
        if (envKey != null && !envKey.isBlank()) {
            props.setProperty("api.key", envKey);
        }

        File f = new File("config.properties");
        if (f.exists()) {
            try (FileInputStream fis = new FileInputStream(f)) {
                props.load(fis);
            } catch (IOException e) {
                System.err.println("[警告] 无法读取配置文件: " + e.getMessage());
            }
        }
    }

    String get(String key, String def) {
        return props.getProperty(key, def);
    }

    String get(String key) {
        return props.getProperty(key);
    }
}

// === File: src/DeepSeekClient.java ===
class DeepSeekClient {
    private final String apiKey;
    private final String apiUrl;
    private final String model;

    DeepSeekClient(String apiKey, String apiUrl, String model) {
        this.apiKey = apiKey;
        this.apiUrl = apiUrl;
        this.model = model;
    }

    String sendMessage(String userMessage) throws IOException {
        // ---- 调试信息 ----
        System.out.println(">>> DEBUG apiKey=" + apiKey);
        System.out.println(">>> DEBUG apiUrl=" + apiUrl);
        System.out.println(">>> DEBUG model=" + model);
        System.out.println(">>> DEBUG userMessage=" + userMessage);
        // -----------------

        if (apiKey == null || apiKey.isBlank()) {
            throw new IOException("API Key 未配置，请在 config.properties 或环境变量中设置。");
        }

        URL url = new URL(apiUrl);
        HttpURLConnection conn = (HttpURLConnection) url.openConnection();
        conn.setRequestMethod("POST");
        conn.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
        conn.setRequestProperty("Authorization", "Bearer " + apiKey);
        conn.setDoOutput(true);
        conn.setConnectTimeout(150000);
        conn.setReadTimeout(150000);

        JSONObject body = new JSONObject();
        body.put("model", model);

        JSONArray messages = new JSONArray();
        messages.put(new JSONObject().put("role", "system").put("content", "你是一个友好的AI助手。"));
        messages.put(new JSONObject().put("role", "user").put("content", userMessage));
        body.put("messages", messages);
        body.put("stream", false);

        byte[] out = body.toString().getBytes(StandardCharsets.UTF_8);
        conn.setFixedLengthStreamingMode(out.length);

        try (OutputStream os = conn.getOutputStream()) {
            os.write(out);
        }

        int code = conn.getResponseCode();
        System.out.println(">>> DEBUG HTTP code=" + code);

        InputStream is = (code >= 200 && code < 300) ? conn.getInputStream() : conn.getErrorStream();
        if (is == null) {
            throw new IOException("服务器未返回响应流。HTTP 状态码: " + code);
        }

        StringBuilder resp = new StringBuilder();
        try (BufferedReader br = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8))) {
            String line;
            while ((line = br.readLine()) != null) {
                resp.append(line);
            }
        }

        if (code < 200 || code >= 300) {
            throw new IOException("API Error " + code + ": " + resp);
        }

        System.out.println("API Response: " + resp);

        return extractTextFromResponse(resp.toString());
    }

    private String extractTextFromResponse(String jsonResponse) {
        try {
            JSONObject root = new JSONObject(jsonResponse);
            JSONArray choices = root.optJSONArray("choices");
            if (choices != null && choices.length() > 0) {
                JSONObject first = choices.optJSONObject(0);
                if (first != null) {
                    if (first.has("message")) {
                        JSONObject message = first.getJSONObject("message");
                        return message.optString("content", "").trim();
                    } else if (first.has("text")) {
                        return first.optString("text", "").trim();
                    }
                }
            }
            return jsonResponse;
        } catch (Exception e) {
            e.printStackTrace();
            return jsonResponse;
        }
    }
}

// === File: src/ChatWindow.java ===
class ChatWindow extends JFrame {
    private final JTextPane chatPane = new JTextPane();
    private final JTextField inputField = new JTextField();
    private final JButton sendBtn = new JButton("发送");
    private final JButton clearBtn = new JButton("清空对话");

    private final ConfigLoader config = new ConfigLoader();
    private final DeepSeekClient client;

    ChatWindow() {
        setTitle("DeepSeek 智能聊天 (Demo)");
        setSize(700, 500);
        setDefaultCloseOperation(JFrame.EXIT_ON_CLOSE);
        setLocationRelativeTo(null);

        String apiKey = config.get("api.key");
        String apiUrl = config.get("api.url", "https://api.deepseek.com/v1/chat/completions");
        String model = config.get("model", "deepseek-chat");
        client = new DeepSeekClient(apiKey, apiUrl, model);

        initUI();
    }

    private void initUI() {
        chatPane.setEditable(false);
        chatPane.setContentType("text/html");
        JScrollPane scroll = new JScrollPane(chatPane);

        JPanel bottom = new JPanel(new BorderLayout(6, 6));
        bottom.add(inputField, BorderLayout.CENTER);

        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT));
        buttons.add(sendBtn);
        buttons.add(clearBtn);
        bottom.add(buttons, BorderLayout.EAST);

        add(scroll, BorderLayout.CENTER);
        add(bottom, BorderLayout.SOUTH);

        inputField.addKeyListener(new KeyAdapter() {
            @Override
            public void keyPressed(KeyEvent e) {
                if (e.getKeyCode() == KeyEvent.VK_ENTER) {
                    sendMessage();
                    e.consume();
                }
            }
        });

        sendBtn.addActionListener(e -> sendMessage());
        clearBtn.addActionListener(e -> chatPane.setText(""));

        appendAssistant("你好！我是你的虚拟助手，开始聊天吧～");
    }

    private void sendMessage() {
        String text = inputField.getText().trim();
        if (text.isEmpty()) return;

        appendUser(text);
        inputField.setText("");
        inputField.setEnabled(false);
        sendBtn.setEnabled(false);

        SwingWorker<String, Void> worker = new SwingWorker<>() {
            @Override
            protected String doInBackground() {
                try {
                    return client.sendMessage(text);
                } catch (IOException ex) {
                    ex.printStackTrace();
                    return "__ERROR__:" + ex.getMessage();
                }
            }

            @Override
            protected void done() {
                inputField.setEnabled(true);
                sendBtn.setEnabled(true);
                try {
                    String resp = get();
                    if (resp.startsWith("__ERROR__:")) {
                        String err = resp.substring("__ERROR__:".length());
                        JOptionPane.showMessageDialog(ChatWindow.this,
                                "API 调用失败：" + err, "错误", JOptionPane.ERROR_MESSAGE);
                        appendAssistant("（调用失败）" + err);
                    } else {
                        appendAssistant(resp);
                    }
                } catch (Exception ex) {
                    ex.printStackTrace();
                    JOptionPane.showMessageDialog(ChatWindow.this,
                            "后台任务异常：" + ex.getMessage(), "错误", JOptionPane.ERROR_MESSAGE);
                }
            }
        };
        worker.execute();
    }

    private void appendUser(String msg) {
        appendHtml("<div style='text-align:right;color:blue;'><b>你：</b> " + escape(msg) + "</div>");
    }

    private void appendAssistant(String msg) {
        appendHtml("<div style='text-align:left;color:green;'><b>助手：</b> " + escape(msg) + "</div>");
    }

    private void appendHtml(String html) {
        String current = chatPane.getText();
        if (!current.startsWith("<html>")) {
            current = "<html><body>" + current + "</body></html>";
        }
        int idx = current.lastIndexOf("</body>");
        String updated = current.substring(0, idx) + html + current.substring(idx);
        chatPane.setText(updated);
    }

    private String escape(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\n", "<br/>");
    }
}
