package com.yhn.lightchat;

import static com.yhn.lightchat.Protocol.*;

import static java.nio.charset.StandardCharsets.UTF_8;

import org.json.*;

import java.io.*;
import java.security.*;
import java.security.interfaces.RSAPublicKey;
import java.util.*;

public final class Offline {
    static int checks;

    static void check(boolean ok) {
        if (!ok) throw new AssertionError("case " + (checks + 1));
        checks++;
    }

    interface Attempt {
        void test() throws Exception;
    }

    static void reject(Attempt attempt) throws Exception {
        try {
            attempt.test();
            throw new AssertionError("case " + (checks + 1) + " unexpectedly accepted");
        } catch (IllegalArgumentException | IOException | GeneralSecurityException expected) {
            checks++;
        }
    }

    static void auth() throws Exception {
        Login a = new Login(8765, "");
        check(a.url("urn:uuid:test").contains("code_challenge_method=S256"));
        check(
                challenge("dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk")
                        .equals("E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM"));
        String req =
                "GET /auth/callback?state="
                        + a.state
                        + "&code=a%2Bb&client_id=client HTTP/1.1\r\nHost: 127.0.0.1:8765\r\n\r\n";
        check(Arrays.equals(a.parse(req), new String[] {"client", "a+b"}));
        check(a.parse(req.replace(a.state, "bad")) == null);
        check(a.parse(req.replace("8765", "4567")) == null);
        check(a.parse(req.replace("code=", "state=again&code=")) == null);
        check(a.parse(req.replace("Host:", "host: 127.0.0.1:8765\r\nHost:")) == null);
        reject(() -> a.parse(req.replace("code=", "error=")));
        reject(() -> a.parse(req.replace("&client_id=client", "")));
        KeyPairGenerator gen = KeyPairGenerator.getInstance("RSA");
        gen.initialize(2048);
        KeyPair pair = gen.generateKeyPair();
        RSAPublicKey pub = (RSAPublicKey) pair.getPublic();
        JSONArray keys =
                new JSONArray()
                        .put(
                                obj(
                                        "kid",
                                        "one",
                                        "kty",
                                        "RSA",
                                        "n",
                                        b64(pub.getModulus().toByteArray()),
                                        "e",
                                        b64(pub.getPublicExponent().toByteArray())));
        JSONObject claims =
                obj(
                        "iss", AUTH, "sub", "me", "aud", "client", "nonce", a.nonce, "exp", 1001,
                        "iat", 900);
        String msg =
                b64(obj("alg", "RS256", "kid", "one").toString().getBytes(UTF_8))
                        + "."
                        + b64(claims.toString().getBytes(UTF_8));
        Signature sign = Signature.getInstance("SHA256withRSA");
        sign.initSign(pair.getPrivate());
        sign.update(msg.getBytes(UTF_8));
        byte[] sig = sign.sign();
        String jwt = msg + "." + b64(sig);
        check(a.verify(jwt, keys, "client", "me", 1000).getString("sub").equals("me"));
        reject(() -> a.verify(jwt, keys, "client", "other", 1000));
        reject(() -> a.verify(jwt, keys, "client", "me", 1001));
        reject(() -> a.verify(jwt, keys, "wrong", "me", 1000));
        reject(() -> new Login(8765, "").verify(jwt, keys, "client", "me", 1000));
        sig[0] ^= 1;
        reject(() -> a.verify(msg + "." + b64(sig), keys, "client", "me", 1000));
    }

    static void payload() throws Exception {
        Model model =
                new Model(
                        obj(
                                "slug",
                                "m",
                                "supported_reasoning_levels",
                                new JSONArray()
                                        .put("none")
                                        .put(obj("effort", "high"))
                                        .put("high")
                                        .put("BAD!"),
                                "context_window",
                                128000));
        check(
                model.levels.size() == 2
                        && model.choose("unsupported").isEmpty()
                        && model.window == 128000);
        JSONArray a = new JSONArray();
        for (int i = 0; i < 22; i++)
            a.put(obj("role", "user", "content", "q" + i, "files", "private"))
                    .put(obj("role", "assistant", "content", "答", "summary", "private"));
        check(
                new ContextSize(model, a, "next", Collections.emptyList(), WebSearch.Mode.OFF).start
                        == 0);
        check(
                new ContextSize(
                                model,
                                a,
                                "x".repeat(LIMIT),
                                Collections.emptyList(),
                                WebSearch.Mode.OFF)
                        .tooLarge);
        check(estimate("中文") == 2);
        FilePart pdf = new FilePart("p.pdf", "application/pdf", new byte[] {1, 2, 3});
        FilePart photo = new FilePart("image.jpg", "image/jpeg", new byte[] {4, 5, 6});
        JSONObject r = request(model, a, "next", Arrays.asList(pdf, photo), "high", true);
        check(
                !r.getBoolean("store")
                        && r.getBoolean("stream")
                        && !r.toString().contains("private"));
        check(r.getJSONObject("reasoning").getString("summary").equals("auto"));
        check(r.getJSONObject("reasoning").getString("effort").equals("high"));
        JSONArray input = r.getJSONArray("input");
        check(input.length() == 45);
        check(input.getJSONObject(0).getString("content").equals("q0"));
        JSONArray parts = input.getJSONObject(44).getJSONArray("content");
        check(
                parts.getJSONObject(1)
                        .getString("file_data")
                        .equals("data:application/pdf;base64,AQID"));
        check(parts.getJSONObject(2).getString("image_url").equals("data:image/jpeg;base64,BAUG"));
        check(
                !request(model, a, "x", Collections.emptyList(), "none", true)
                        .getJSONObject("reasoning")
                        .has("summary"));
        check(!request(model, a, "x", Collections.emptyList(), "invalid", false).has("reasoning"));
        Model plain =
                new Model(
                        obj(
                                "slug",
                                "t",
                                "input_modalities",
                                new JSONArray().put("text"),
                                "supports_reasoning_summaries",
                                false));
        check(!request(plain, a, "x", Collections.emptyList(), "high", true).has("reasoning"));
        reject(() -> request(plain, a, "x", Arrays.asList(photo), "", true));
        reject(() -> request(model, a, "x", Collections.nCopies(5, pdf), "", true));
        reject(
                () ->
                        request(
                                model,
                                a,
                                "x",
                                Arrays.asList(new FilePart("x", "text/plain", new byte[MAX + 1])),
                                "",
                                true));
    }

    static void search() throws Exception {
        Model model = new Model(obj("slug", "m", "context_window", 272000));
        JSONArray a = new JSONArray();
        for (int i = 0; i < 60; i++)
            a.put(obj("role", "user", "content", "q" + i))
                    .put(obj("role", "assistant", "content", "保".repeat(1500)));
        List<FilePart> empty = Collections.emptyList();
        ContextSize large = new ContextSize(model, a, "next", empty, WebSearch.Mode.OFF);
        check(large.start == 0 && large.chars > 48000 && large.budget == 217600);
        Model small = new Model(obj("slug", "s", "context_window", 16000));
        // A model switch can trim the submitted context, never the displayed history.
        String intact = a.toString();
        JSONObject shorter = request(small, a, "draft", empty, "high", false);
        check(shorter.getString("model").equals("s") && !shorter.has("reasoning"));
        check(shorter.getJSONArray("input").length() < a.length());
        JSONObject restored = request(model, a, "draft", empty, "", false);
        check(restored.getString("model").equals("m"));
        check(restored.getJSONArray("input").length() == a.length() + 1);
        check(
                restored.getJSONArray("input")
                        .getJSONObject(a.length())
                        .getString("content")
                        .equals("draft"));
        check(a.toString().equals(intact));
        ContextSize shortInput = new ContextSize(small, a, "next", empty, WebSearch.Mode.AUTO);
        check(
                shortInput.start > 0
                        && shortInput.start % 2 == 0
                        && shortInput.tokens <= shortInput.budget);
        check(
                shortInput.budget
                        < new ContextSize(small, a, "next", empty, WebSearch.Mode.OFF).budget);
        check(
                new ContextSize(new Model(obj("slug", "u")), a, "next", empty, WebSearch.Mode.OFF)
                                .budget
                        == 26215);
        check(!request(model, a, "next", empty, "", false).has("tools"));
        check(WebSearch.Mode.read("unknown") == WebSearch.Mode.OFF);
        JSONObject required = request(model, a, "next", empty, "", false, WebSearch.Mode.ALWAYS);
        check(
                required.getJSONArray("tools")
                        .getJSONObject(0)
                        .getString("type")
                        .equals("web_search"));
        check(
                required.getString("tool_choice").equals("required")
                        && required.getJSONArray("input").length() == 121);
        JSONObject auto = request(small, a, "next", empty, "", false, WebSearch.Mode.AUTO);
        check(auto.getString("tool_choice").equals("auto"));
        check(
                auto.getJSONArray("input")
                        .getJSONObject(0)
                        .getString("content")
                        .equals("q" + shortInput.start / 2));
        check(auto.getJSONArray("input").length() == a.length() - shortInput.start + 1);
        FilePart web = new FilePart("example", "网页正文中文");
        JSONObject body = request(model, new JSONArray(), "总结", Arrays.asList(web), "", false);
        check(body.has("instructions") && !body.has("tools"));
        check(
                body.getJSONArray("input")
                        .getJSONObject(0)
                        .getJSONArray("content")
                        .getJSONObject(1)
                        .getString("text")
                        .equals(web.page));
        check(
                new ContextSize(
                                        model,
                                        new JSONArray(),
                                        "总结",
                                        Arrays.asList(web),
                                        WebSearch.Mode.OFF)
                                .tokens
                        == 16);
        reject(() -> request(small, a, "长".repeat(15000), empty, "", false));
        reject(
                () ->
                        request(
                                small,
                                a,
                                "总结",
                                Arrays.asList(new FilePart("web", "字".repeat(14000))),
                                "",
                                false));
        Stream s = new Stream(false, WebSearch.Mode.ALWAYS);
        check(s.web.result().contains("未经"));
        s.frame(obj("type", "response.web_search_call.searching").toString(), 20);
        check(s.web.state().equals("正在联网搜索") && !s.web.completed);
        s.frame(
                obj(
                                "type",
                                "response.output_item.added",
                                "item",
                                obj(
                                        "type",
                                        "web_search_call",
                                        "status",
                                        "in_progress",
                                        "action",
                                        obj("type", "open_page")))
                        .toString(),
                23);
        check(s.web.state().contains("网页"));
        s.frame(obj("type", "response.web_search_call.completed").toString(), 25);
        check(s.web.result().equals("已联网"));
        s.frame(
                obj("type", "response.output_text.delta", "output_index", 1, "delta", "前文")
                        .toString(),
                27);
        s.frame(
                obj("type", "response.output_text.delta", "output_index", 2, "delta", "新消息。")
                        .toString(),
                28);
        JSONObject ref =
                obj(
                        "type",
                        "url_citation",
                        "url",
                        "https://example.org/a(b)",
                        "title",
                        "原始来源",
                        "end_index",
                        3,
                        "start_index",
                        0,
                        "extra",
                        "SECRET");
        s.frame(
                obj(
                                "type",
                                "response.output_text.annotation.added",
                                "output_index",
                                2,
                                "annotation",
                                ref)
                        .toString(),
                30);
        JSONObject message =
                obj(
                        "type",
                        "message",
                        "content",
                        new JSONArray()
                                .put(
                                        obj(
                                                "type",
                                                "output_text",
                                                "text",
                                                "新消息。",
                                                "annotations",
                                                new JSONArray().put(ref))));
        s.frame(
                obj("type", "response.output_item.done", "item", message, "output_index", 2)
                        .toString(),
                31);
        s.frame(
                obj(
                                "type",
                                "response.completed",
                                "response",
                                obj(
                                        "output",
                                        new JSONArray()
                                                .put(
                                                        obj(
                                                                "type",
                                                                "web_search_call",
                                                                "status",
                                                                "completed"))
                                                .put(
                                                        obj(
                                                                "type",
                                                                "message",
                                                                "content",
                                                                new JSONArray()
                                                                        .put(obj("text", "前文"))))
                                                .put(message)))
                        .toString(),
                32);
        s.finish();
        check(
                s.web.citations().length() == 1
                        && s.web.citations().getJSONObject(0).getInt("end_index") == 5);
        check(
                WebSearch.inline(s.text.toString(), s.web.citations())
                        .equals("前文新消息 [来源 1](https://example.org/a%28b%29)。"));
        String snippet = "```\nabc\n```";
        check(WebSearch.inline(snippet, s.web.citations()).equals(snippet));
        Stream snapshot = new Stream(false, WebSearch.Mode.ALWAYS);
        snapshot.frame(
                obj(
                                "type",
                                "response.completed",
                                "response",
                                obj(
                                        "output",
                                        new JSONArray()
                                                .put(
                                                        obj(
                                                                "type",
                                                                "web_search_call",
                                                                "status",
                                                                "completed"))
                                                .put(message)))
                        .toString(),
                98);
        snapshot.finish();
        check(
                snapshot.web.completed
                        && snapshot.text.toString().equals("新消息。")
                        && snapshot.first == 98);
        check(snapshot.web.citations().length() == 1);
        check(
                !WebSearch.link("javascript:alert(1)")
                        && !WebSearch.link("file:///data")
                        && !WebSearch.link("https://a@b.org"));
        check(
                WebSearch.clean(
                                        new JSONArray()
                                                .put(
                                                        obj(
                                                                "type",
                                                                "url_citation",
                                                                "url",
                                                                "intent://a")))
                                .length()
                        == 0);
        JSONObject chat = continuation(obj("title", "web", "messages", new JSONArray()), "新消息。");
        chat.getJSONArray("messages")
                .getJSONObject(1)
                .put("citations", new JSONArray().put(ref))
                .put("webStatus", "已联网");
        JSONObject library = obj("threads", new JSONArray().put(chat), "webMode", "ALWAYS");
        String clean = ChatSync.portable(library).toString();
        check(
                clean.contains("原始来源")
                        && !clean.contains("SECRET")
                        && !clean.contains("ALWAYS")
                        && clean.contains("已联网"));
        Stream fail = new Stream(false, WebSearch.Mode.AUTO);
        check(fail.web.result().equals("本次未联网"));
        fail.frame(obj("type", "response.web_search_call.failed").toString(), 5);
        check(fail.web.result().contains("联网失败"));
        reject(
                () ->
                        fail.frame(
                                obj("type", "error", "message", "web_search not supported")
                                        .toString(),
                                8));
    }

    static void stream() throws Exception {
        Stream wire = new Stream(true);
        check(!wire.line(": ping", 1));
        check(!wire.line("event: response.output_text.delta", 2));
        check(!wire.line("data: {\"type\":\"response.output_text.delta\",", 3));
        check(!wire.line("data: \"delta\":\"平板 ✅\"}", 4));
        check(wire.line("", 5) && wire.text.toString().equals("平板 ✅"));
        wire.line("data: {\"type\":\"response.completed\"}", 6);
        check(wire.line(null, 7) && wire.done);
        wire.finish();
        Stream s = new Stream(true);
        s.frame(obj("type", "response.reasoning_text.delta", "delta", "ignored").toString(), 1);
        check(s.text.length() == 0 && s.summary().isEmpty());
        String delta =
                obj("type", "response.reasoning_summary_text.delta", "delta", "摘要").toString();
        s.frame(delta, 10);
        s.frame(obj("type", "response.reasoning_summary_text.done", "text", "摘要").toString(), 20);
        s.frame(obj("type", "response.output_text.delta", "delta", "你").toString(), 123);
        s.frame(obj("type", "response.output_text.delta", "delta", "好").toString(), 456);
        reject(s::finish);
        s.frame(
                obj(
                                "type",
                                "response.completed",
                                "response",
                                obj(
                                        "usage",
                                        obj("input_tokens", 17, "output_tokens", 21),
                                        "output",
                                        new JSONArray()
                                                .put(
                                                        obj(
                                                                "type",
                                                                "reasoning",
                                                                "summary",
                                                                new JSONArray()
                                                                        .put(
                                                                                obj(
                                                                                        "type",
                                                                                        "summary_text",
                                                                                        "text",
                                                                                        "摘要"))))))
                        .toString(),
                600);
        s.finish();
        check(s.summary().equals("摘要") && s.text.toString().equals("你好") && s.first == 123);
        check(s.usage.optLong("output_tokens") == 21);
        Stream muted = new Stream(false);
        muted.frame(delta, 90);
        check(muted.summary().isEmpty());
        reject(() -> muted.frame(obj("type", "response.failed").toString(), 100));
    }

    static void math() {
        Formula f = new Formula("G(\\omega)=20\\lg|H(e^{j\\omega})|");
        check(f.text.toString().equals("G(ω)=20lg|H(ejω)|"));
        Formula.Script sup = f.scripts.get(0);
        check(sup.up && f.text.substring(sup.from, sup.to).equals("jω"));
        Formula g =
                new Formula(
                        "\\boxed{\\mathcal{L}_{GAN}=\\frac{1}{2}\\mathbb{E}_{x}\\left[D_{\\mathrm{3D}}(x)\\r"
                            + "ight]}");
        check(g.text.toString().equals("ℒGAN=(1) / (2)𝔼x[D3D(x)]"));
        check(g.scripts.size() == 3 && !g.scripts.get(0).up);
        for (String bad : new String[] {"\\mystery{x}", "\\frac{a}", "{".repeat(300)})
            check(new Formula(bad).text.toString().equals(bad));
    }

    static double luminance(int color) {
        double result = 0;
        int shift = 16;
        for (double weight : new double[] {0.2126, 0.7152, 0.0722}) {
            double channel = ((color >> shift) & 255) / 255.0;
            result +=
                    weight
                            * (channel <= 0.04045
                                    ? channel / 12.92
                                    : Math.pow((channel + 0.055) / 1.055, 2.4));
            shift -= 8;
        }
        return result;
    }

    static boolean readable(int foreground, int background) {
        double a = luminance(foreground), b = luminance(background);
        return (Math.max(a, b) + 0.05) / (Math.min(a, b) + 0.05) >= 4.5;
    }

    static void appearance() {
        check(Appearance.Mode.read("") == Appearance.Mode.SYSTEM);
        check(Appearance.Mode.read("unknown") == Appearance.Mode.SYSTEM);
        for (Appearance.Mode mode : Appearance.Mode.values()) {
            check(Appearance.Mode.read(mode.name()) == mode);
            for (boolean night : new boolean[] {false, true}) {
                Appearance screen = new Appearance(412, 1, mode, night);
                Appearance.Mode system = night ? Appearance.Mode.DARK : Appearance.Mode.LIGHT;
                check(screen.resolved == (mode == Appearance.Mode.SYSTEM ? system : mode));
                for (int surface : new int[] {screen.bg, screen.card, screen.soft, screen.tint}) {
                    check(readable(screen.ink, surface));
                    check(readable(screen.accent, surface));
                }
                check(
                        readable(screen.muted, screen.bg)
                                && readable(screen.muted, screen.card)
                                && readable(screen.muted, screen.soft));
                check(
                        readable(screen.warning, screen.bg)
                                && readable(screen.onAccent, screen.accent));
            }
        }
        Appearance dark = new Appearance(412, 1, Appearance.Mode.DARK, false);
        Appearance late = new Appearance(412, 1, Appearance.Mode.MIDNIGHT, false);
        check(luminance(late.bg) < luminance(dark.bg) && luminance(late.ink) < luminance(dark.ink));
        check(Appearance.shortCount(999).equals("999"));
        check(Appearance.shortCount(1000).equals("1k"));
        check(Appearance.shortCount(1251).equals("1.3k"));
        check(Appearance.shortCount(272000).equals("272k"));
        check(Protocol.title("ultra").equals("极致"));
        check(Protocol.title("persistent").equals("持续"));
        check(Protocol.title("future").equals("future"));
        check(!Appearance.Animations.SYSTEM.enabled(false));
        check(Appearance.Animations.SYSTEM.enabled(true));
        check(Appearance.Animations.COMPAT.enabled(false));
        check(Appearance.Animations.COMPAT.enabled(true));
        check(!Appearance.Animations.OFF.enabled(true));
        check(!Appearance.Animations.OFF.enabled(false));
        check(Appearance.Animations.read("COMPAT") == Appearance.Animations.COMPAT);
        check(Appearance.Animations.read(null) == Appearance.Animations.SYSTEM);
        int[] actions = {0};
        PanelExit exit = new PanelExit();
        check(exit.begin(() -> actions[0]++));
        check(exit.closing() && actions[0] == 0);
        check(!exit.begin(() -> actions[0] += 10));
        exit.finish(true);
        check(!exit.closing() && actions[0] == 1);
        exit.finish(true);
        check(actions[0] == 1 && !exit.begin(null));
        PanelExit interrupted = new PanelExit();
        interrupted.begin(() -> actions[0]++);
        interrupted.finish(false);
        interrupted.finish(true);
        check(actions[0] == 1);
        PanelExit back = new PanelExit();
        check(back.begin(null) && !back.begin(() -> actions[0]++));
        back.finish(true);
        check(actions[0] == 1);
        // Lifting a finger just above the end must not reactivate automatic scrolling.
        check(!Appearance.followsLatest(true, 400, 396, 4, 8));
        check(!Appearance.followsLatest(false, 396, 396, 4, 8));
        check(!Appearance.followsLatest(false, 320, 330, 70, 8));
        check(Appearance.followsLatest(false, 390, 396, 4, 8));
        check(Appearance.followsLatest(false, 360, 360, 0, 8));
        check(Appearance.followsLatest(true, 200, 202, 180, 8));
        // Floating window, split view, sidebar breakpoint and full tablet.
        for (int width : new int[] {280, 320, 360, 412, 600, 849, 850, 1024, 1238, 1440}) {
            Appearance layout = new Appearance(width, 1, Appearance.Mode.SYSTEM, false);
            check(layout.wide == (width >= 850));
            check(layout.mainWidth == width - (width >= 850 ? 262 : 0));
            int content = layout.mainWidth - 2 * layout.gutter;
            check(content <= 761 && layout.promptWidth == Math.min(content, 420));
            int inner = content - 2 * Appearance.INSET;
            check(inner - 2 * layout.actionWidth >= 120 && inner - layout.actionWidth - 60 >= 100);
            check(2 * layout.modeWidth() + 12 + 2 * Appearance.ICON_BUTTON <= inner);
            int titleStart = Appearance.TOOLBAR_EDGE + Appearance.ICON_BUTTON;
            int titleEnd = layout.mainWidth - Appearance.TOOLBAR_EDGE - Appearance.ICON_BUTTON;
            check(Appearance.TOOLBAR_EDGE < layout.gutter && titleEnd - titleStart >= 150);
            check(titleStart + titleEnd == layout.mainWidth);
            for (float scale : new float[] {1.3f, 1.8f, 2f}) {
                Appearance large = new Appearance(width, scale, Appearance.Mode.DARK, true);
                check(
                        large.compact == (inner < 336 * scale)
                                && 2 * large.modeWidth() + 12 + 2 * Appearance.ICON_BUTTON
                                        <= inner);
            }
        }
    }

    static final class Capture implements Markdown.Sink {
        final Markdown parser = new Markdown();
        final List<String> committed = new ArrayList<>();
        String pending = "";

        public void show(Markdown.Kind kind, String title, String value, boolean sealed) {
            pending = kind + "|" + title + "|" + value;
            if (sealed) {
                committed.add(pending);
                pending = "";
            }
        }

        void show(String raw) {
            parser.update(raw, false, this);
        }

        List<String> finish(String raw) {
            parser.update(raw, true, this);
            if (!pending.isEmpty()) throw new AssertionError("uncommitted tail: " + pending);
            return committed;
        }
    }

    static void rendering() {
        check(Markdown.preview("**逐字").equals("**逐字**"));
        check(Markdown.preview("**逐字*").equals("**逐字**"));
        check(Markdown.preview("示例 `code").equals("示例 `code`"));
        check(Markdown.preview("频率 \\(\\ome").equals("频率 …"));
        check(Markdown.preview("频率 \\(\\omega\\)").equals("频率 \\(\\omega\\)"));
        check(Markdown.preview("**增益 $x^").equals("**增益 …**"));
        check(Markdown.preview("价格 $20").equals("价格 $20"));
        check(Markdown.preview("见[说明](https://exam").equals("见说明"));
        check(Markdown.preview("##").isEmpty());
        check(Markdown.preview("``").isEmpty());
        check(
                Arrays.equals(
                        Markdown.cells("| `x|y` | \\( |h| \\) | a\\|b |"),
                        new String[] {" `x|y` ", " \\( |h| \\) ", " a|b "}));
        Capture c = new Capture();
        String answer = "## 增益\n\n";
        c.show(answer + "\\[\nG(\\ome");
        check(c.committed.equals(Arrays.asList("TEXT||## 增益")));
        check(c.pending.startsWith("WAIT|") && !c.pending.contains("ome"));
        answer += "\\[\nG(\\omega)=20\\lg|H(e^{j\\omega})|\n\\]";
        c.show(answer);
        check(c.committed.size() == 2 && c.committed.get(1).startsWith("MATH|公式|G("));
        answer += "\n```python\nif True:\n    print('好')\n";
        c.show(answer + "``");
        check(c.pending.equals("CODE|python|if True:\n    print('好')"));
        answer += "```\n|第一列|第二列|\n";
        c.show(answer + "|:-");
        check(c.committed.size() == 3 && c.pending.equals("TABLE|||第一列|第二列|"));
        answer += "|:---|---:|\n|1|";
        c.show(answer);
        check(c.pending.equals("TABLE|||第一列|第二列|\n|1|"));
        answer += "2|\n\n**结束**";
        c.show(answer);
        check(c.committed.size() == 4 && c.pending.equals("TEXT||**结束**"));
        check(c.finish(answer).size() == 5);
        for (String raw :
                new String[] {
                    answer,
                    answer.replace("\n", "\r\n"),
                    "\\[unclosed",
                    "a | b\n---|---\n1 | 2\n\nOK",
                    "| 普通文本\n不是表格",
                    "$$\\frac{a}{b}$$随后\n- 内容",
                    "~~~cpp\n你好\n~~~\n> **标题**",
                    "```\n  # 未闭合代码\n",
                    "一行\n".repeat(155) + "# 最后"
                }) {
            List<String> expected = new Capture().finish(raw);
            for (int step : new int[] {1, 2, 7, 23}) {
                Capture incremental = new Capture();
                for (int end = step; end <= raw.length(); end += step) {
                    incremental.show(raw.substring(0, end));
                    if (!expected.subList(0, incremental.committed.size())
                            .equals(incremental.committed))
                        throw new AssertionError("premature commit at " + end + " in " + raw);
                }
                check(expected.equals(incremental.finish(raw)));
            }
        }
    }

    static JSONObject continuation(JSONObject original, String answer) throws Exception {
        JSONObject fork = new JSONObject(original.toString());
        fork.getJSONArray("messages")
                .put(obj("role", "user", "content", "继续"))
                .put(obj("role", "assistant", "content", answer));
        ChatSync.stamp(fork);
        return fork;
    }

    static void sync() throws Exception {
        JSONObject initial =
                obj(
                        "title",
                        "对话一",
                        "messages",
                        new JSONArray()
                                .put(
                                        obj(
                                                "role",
                                                "user",
                                                "content",
                                                "题目",
                                                "files",
                                                "SECRET.jpg",
                                                "file_data",
                                                "SECRET"))
                                .put(
                                        obj(
                                                "role",
                                                "assistant",
                                                "content",
                                                "原回答",
                                                "summary",
                                                "公开摘要",
                                                "refresh",
                                                "SECRET",
                                                "usage",
                                                obj(
                                                        "input_tokens",
                                                        10,
                                                        "output_tokens",
                                                        50,
                                                        "other",
                                                        "SECRET"))));
        JSONObject phone =
                obj(
                        "threads",
                        new JSONArray().put(initial),
                        "session",
                        "SECRET",
                        "model",
                        "SECRET",
                        "syncFolder",
                        obj("key", "SECRET", "uri", "SECRET"));
        check(ChatSync.prepare(phone));
        String old = ChatSync.tip(initial);
        check(!ChatSync.prepare(phone) && ChatSync.tip(initial).equals(old) && old.length() == 43);
        JSONObject safe = ChatSync.portable(phone);
        check(!safe.toString().contains("SECRET") && safe.toString().contains("公开摘要"));
        check(phone.toString().contains("SECRET.jpg"));
        char[] password = "test-passphrase-not-a-user-key".toCharArray();
        reject(() -> ChatSync.derive("short".toCharArray(), "alice"));
        byte[] key = ChatSync.derive(password, "alice");
        byte[] data = ChatSync.encrypt(phone, key);
        check(!new String(data, UTF_8).contains("原回答"));
        check(!Arrays.equals(data, ChatSync.encrypt(phone, key)));
        JSONObject restored = ChatSync.decrypt(data, ChatSync.derive(password, "alice"));
        check(restored.toString().equals(safe.toString()));
        reject(() -> ChatSync.decrypt(data, ChatSync.derive(password, "bob")));
        reject(
                () ->
                        ChatSync.decrypt(
                                data,
                                ChatSync.derive("different-password".toCharArray(), "alice")));
        byte[] bad = data.clone();
        bad[23] ^= 1;
        reject(() -> ChatSync.decrypt(bad, key));
        reject(() -> ChatSync.decrypt(new byte[15], key));
        reject(() -> ChatSync.decrypt(Arrays.copyOf(data, data.length - 1), key));
        JSONObject tablet = obj("threads", new JSONArray());
        ChatSync.merge(tablet, restored);
        ChatSync.merge(tablet, restored);
        check(tablet.getJSONArray("threads").length() == 1);
        JSONObject left = continuation(initial, "手机回复"), right = continuation(initial, "平板回复");
        phone.put("threads", new JSONArray().put(left));
        tablet.put("threads", new JSONArray().put(right));
        ChatSync.merge(phone, ChatSync.portable(tablet));
        ChatSync.merge(tablet, ChatSync.portable(phone));
        check(
                phone.getJSONArray("threads").length() == 2
                        && tablet.getJSONArray("threads").length() == 2);
        check(ChatSync.portable(phone).toString().equals(ChatSync.portable(tablet).toString()));
        check(phone.getString("model").equals("SECRET"));
        ChatSync.merge(phone, restored);
        check(phone.getJSONArray("threads").length() == 2);
        ChatSync.forget(phone, left);
        phone.put("threads", new JSONArray().put(right));
        ChatSync.merge(tablet, ChatSync.portable(phone));
        ChatSync.merge(tablet, restored);
        check(tablet.getJSONArray("threads").length() == 1);
        check(
                ChatSync.tip(tablet.getJSONArray("threads").getJSONObject(0))
                        .equals(ChatSync.tip(right)));
        JSONObject offline = continuation(left, "离线续写");
        ChatSync.merge(tablet, ChatSync.portable(obj("threads", new JSONArray().put(offline))));
        check(tablet.getJSONArray("threads").length() == 2);
        JSONObject later = continuation(right, "新增");
        ChatSync.merge(tablet, ChatSync.portable(obj("threads", new JSONArray().put(later))));
        check(
                tablet.getJSONArray("threads").length() == 2
                        && ChatSync.contains(later, ChatSync.tip(right)));
        check(!ChatSync.contains(later, ChatSync.tip(left)));
        check(!ChatSync.decrypt(ChatSync.encrypt(tablet, key), key).toString().contains("SECRET"));
    }

    static final class Cloud implements NutSync.Store {
        Map<String, byte[]> files = new HashMap<>();
        int writes, reads;
        boolean fail;
        int lastSize;

        public byte[] get(String name) {
            reads++;
            return files.get(name);
        }

        public void put(String name, byte[] encrypted) throws IOException {
            if (fail) throw new IOException();
            check(!name.contains("alice") && !new String(encrypted, UTF_8).contains("SECRET"));
            writes++;
            lastSize = encrypted.length;
            files.put(name, encrypted);
        }
    }

    static JSONObject writer(String slot, String key) throws Exception {
        return obj(
                "slot",
                slot,
                "key",
                key,
                "space",
                NutSync.space("alice"),
                "owner",
                random(),
                "appPassword",
                "SECRET");
    }

    static void nut() throws Exception {
        Cloud store = new Cloud();
        String key = random();
        JSONObject phone = writer("phone", key), tablet = writer("tablet", key);
        NutSync p = new NutSync(store, phone), t = new NutSync(store, tablet);
        JSONObject root =
                continuation(
                        obj("title", "notes", "messages", new JSONArray()),
                        "SECRET" + String.join("", Collections.nCopies(70000, "x")));
        JSONObject a =
                obj("threads", new JSONArray().put(root), "syncFolder", phone, "secret", "SECRET");
        JSONObject b = obj("threads", new JSONArray(), "syncFolder", tablet);
        p.exchange(a);
        check(store.writes == 2 && store.lastSize < 2048);
        t.exchange(b);
        check(
                store.writes == 3
                        && ChatSync.tip(b.getJSONArray("threads").getJSONObject(0))
                                .equals(ChatSync.tip(root)));
        check(!NutSync.space("alice").equals(NutSync.space("bob")));
        store.reads = 0;
        p.exchange(a);
        t.exchange(b);
        check(store.writes == 3 && store.reads == 4);
        reject(() -> new NutSync(store, writer("phone", random())).exchange(a));
        reject(() -> new NutSync(store, writer("phone", key)).exchange(a));
        check(store.writes == 3);
        JSONObject left = continuation(root, "left"), right = continuation(root, "right");
        a.put("threads", new JSONArray().put(left));
        b.put("threads", new JSONArray().put(right));
        p.exchange(a);
        check(store.lastSize < 2048);
        t.exchange(b);
        p.exchange(a);
        check(
                a.getJSONArray("threads").length() == 2
                        && ChatSync.portable(a).toString().equals(ChatSync.portable(b).toString()));
        for (byte[] bytes : store.files.values()) {
            String decoded = ChatSync.unseal(bytes, bin(key)).toString();
            check(
                    !decoded.contains("appPassword")
                            && !decoded.contains("syncFolder")
                            && !decoded.contains(key));
        }
        ChatSync.forget(a, left);
        a.put("threads", new JSONArray().put(right));
        store.fail = true;
        reject(() -> p.exchange(a));
        store.fail = false;
        p.exchange(a);
        t.exchange(b);
        check(
                b.getJSONArray("threads").length() == 1
                        && ChatSync.tip(b.getJSONArray("threads").getJSONObject(0))
                                .equals(ChatSync.tip(right)));
        JSONObject fresh = obj("threads", new JSONArray());
        JSONObject next = writer("tablet", key).put("replace", true);
        new NutSync(store, next).exchange(fresh);
        check(
                !next.has("replace")
                        && ChatSync.portable(b)
                                .toString()
                                .equals(ChatSync.portable(fresh).toString()));
        reject(() -> t.exchange(b));
        String name = "lc-" + NutSync.space("alice") + "-phone.bin";
        byte[] file = store.files.remove(name);
        reject(() -> p.exchange(a));
        file[file.length - 1] ^= 1;
        store.files.put(name, file);
        reject(() -> p.exchange(a));
    }

    static void nutPairing() throws Exception {
        Cloud store = new Cloud();
        JSONObject p = writer("phone", random()).put("user", "cloud@example.org").put("auto", true);
        JSONObject t =
                writer("tablet", random())
                        .put("space", NutSync.space("other-sub"))
                        .put("user", "cloud@example.org")
                        .put("appPassword", "other-app")
                        .put("auto", false);
        JSONObject phone = obj("threads", new JSONArray()), tab = obj("threads", new JSONArray());
        for (int i = 0; i < 4; i++)
            phone.getJSONArray("threads")
                    .put(
                            continuation(
                                    obj("title", "chat" + i, "messages", new JSONArray()),
                                    String.join("", Collections.nCopies(12000, "x"))));
        new NutSync(store, p).exchange(phone);
        new NutSync(store, t).exchange(tab);
        check(
                phone.getJSONArray("threads").length() == 4
                        && tab.getJSONArray("threads").length() == 0);
        check(!NutSync.sawPeer(p) && NutSync.status(t, 0).contains("尚未读到手机"));
        Map<String, byte[]> legacy = new HashMap<>(store.files);
        String old = t.toString();
        char[] pass = "test passphrase 123".toCharArray();
        String email = "user@example.org";
        JSONObject pairedPhone = NutSync.paired(p, email, pass);
        JSONObject pairedTablet = NutSync.paired(t, " User@Example.org ", pass);
        check(pairedPhone.getString("space").equals(pairedTablet.getString("space")));
        check(!pairedPhone.getString("space").equals(p.getString("space")));
        check(!pairedTablet.has("seen_tablet") && !pairedTablet.has("last"));
        check(pairedPhone.getBoolean("auto") && !pairedTablet.getBoolean("auto"));
        check(pairedTablet.getString("appPassword").equals("other-app"));
        check(!pairedTablet.toString().contains(new String(pass)));
        reject(() -> NutSync.paired(t, "ChatGPT", pass));
        NutSync a = new NutSync(store, pairedPhone), b = new NutSync(store, pairedTablet);
        reject(() -> b.exchange(tab));
        check(store.writes == 2 && t.toString().equals(old));
        a.exchange(phone);
        reject(
                () ->
                        new NutSync(
                                        store,
                                        NutSync.paired(t, email, "other passphrase".toCharArray()))
                                .exchange(tab));
        reject(
                () ->
                        new NutSync(store, NutSync.paired(t, "other@example.org", pass))
                                .exchange(tab));
        check(store.writes == 3 && tab.getJSONArray("threads").length() == 0);
        b.exchange(tab);
        check(tab.getJSONArray("threads").length() == 4 && NutSync.sawPeer(pairedTablet));
        a.exchange(phone);
        check(NutSync.sawPeer(pairedPhone) && store.writes == 4);
        check(ChatSync.portable(tab).toString().equals(ChatSync.portable(phone).toString()));
        tab.getJSONArray("threads")
                .put(continuation(obj("title", "reply", "messages", new JSONArray()), "reply"));
        b.exchange(tab);
        a.exchange(phone);
        check(phone.getJSONArray("threads").length() == 5);
        for (String file : legacy.keySet())
            check(Arrays.equals(legacy.get(file), store.files.get(file)));
    }

    public static void main(String[] args) throws Exception {
        auth();
        payload();
        search();
        stream();
        math();
        appearance();
        rendering();
        sync();
        nut();
        nutPairing();
        System.out.println("Android offline checks passed: " + checks);
    }
}
