using System;
using System.Collections;
using System.Collections.Generic;
using System.Diagnostics;
using System.Drawing;
using System.IO;
using System.Net;
using System.Net.Sockets;
using System.Reflection;
using System.Security.Cryptography;
using System.Text;
using System.Text.RegularExpressions;
using System.Threading;
using System.Threading.Tasks;
using System.Web;
using System.Web.Script.Serialization;
using System.Windows.Forms;

namespace DotMeloDesktop
{
    internal static class Program
    {
        private static HttpListener _listener;
        private static string _baseUrl;
        private static NotifyIcon _tray;
        private static Process _appProc;
        private static readonly JavaScriptSerializer Json = new JavaScriptSerializer { MaxJsonLength = int.MaxValue };
        private const string DesKey = "38346591";
        private const string ChromeUa = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36";

        [STAThread]
        private static void Main(string[] args)
        {
            ServicePointManager.SecurityProtocol = (SecurityProtocolType)3072 | SecurityProtocolType.Tls12;
            ServicePointManager.DefaultConnectionLimit = 32;

            int port = FindFreePort();
            _baseUrl = "http://127.0.0.1:" + port + "/";
            StartHttpServer();

            if (args != null && args.Length > 0 && args[0] == "--self-test")
            {
                try
                {
                    string ping = HttpGetText(_baseUrl + "api/ping");
                    string html = HttpGetText(_baseUrl);
                    string dec = DecodeSaavnUrl("");
                    bool ok = ping.Contains("\"platform\":\"windows\"") && html.Contains("DOTMELO") && dec == "";
                    Console.WriteLine(ok ? "DOTMELO_DESKTOP_SELF_TEST_OK " + _baseUrl : "DOTMELO_DESKTOP_SELF_TEST_FAIL");
                    Environment.ExitCode = ok ? 0 : 1;
                }
                catch (Exception ex)
                {
                    Console.Error.WriteLine("SELF_TEST_ERROR: " + ex.Message);
                    Environment.ExitCode = 1;
                }
                finally
                {
                    try { _listener.Stop(); _listener.Close(); } catch { }
                }
                return;
            }

            Application.EnableVisualStyles();
            Application.SetCompatibleTextRenderingDefault(false);

            _tray = new NotifyIcon
            {
                Icon = LoadAppIcon(),
                Text = "DotMelo Desktop Studio (v1.1.0)",
                Visible = true
            };
            var menu = new ContextMenuStrip();
            menu.Items.Add("Open DotMelo Player", null, (s, e) => LaunchAppWindow());
            menu.Items.Add("Copy Local URL", null, (s, e) => Clipboard.SetText(_baseUrl));
            menu.Items.Add("-");
            menu.Items.Add("Exit DotMelo", null, (s, e) => Shutdown());
            _tray.ContextMenuStrip = menu;
            _tray.DoubleClick += (s, e) => LaunchAppWindow();

            LaunchAppWindow();
            Application.Run();
        }

        private static Icon LoadAppIcon()
        {
            try
            {
                return Icon.ExtractAssociatedIcon(Application.ExecutablePath) ?? SystemIcons.Application;
            }
            catch
            {
                return SystemIcons.Application;
            }
        }

        private static int FindFreePort()
        {
            var l = new TcpListener(IPAddress.Loopback, 0);
            l.Start();
            int port = ((IPEndPoint)l.LocalEndpoint).Port;
            l.Stop();
            return port;
        }

        private static void LaunchAppWindow()
        {
            try
            {
                string profileDir = Path.Combine(
                    Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData),
                    "DotMeloDesktop",
                    "Profile"
                );
                Directory.CreateDirectory(profileDir);

                string edge = FindBrowserExe(new[]
                {
                    Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.ProgramFilesX86), "Microsoft", "Edge", "Application", "msedge.exe"),
                    Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.ProgramFiles), "Microsoft", "Edge", "Application", "msedge.exe"),
                    Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.ProgramFiles), "Google", "Chrome", "Application", "chrome.exe"),
                    Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.ProgramFilesX86), "Google", "Chrome", "Application", "chrome.exe")
                });

                if (!string.IsNullOrEmpty(edge))
                {
                    var psi = new ProcessStartInfo
                    {
                        FileName = edge,
                        Arguments = "--app=\"" + _baseUrl + "\" --window-size=1220,820 --user-data-dir=\"" + profileDir + "\"",
                        UseShellExecute = false
                    };
                    _appProc = Process.Start(psi);
                    if (_appProc != null)
                    {
                        _appProc.EnableRaisingEvents = true;
                        _appProc.Exited += (s, e) =>
                        {
                            // Wait briefly in case browser delegated to another existing window before deciding
                            Task.Delay(1200).ContinueWith(_ =>
                            {
                                try
                                {
                                    if (_tray != null && _tray.Visible)
                                    {
                                        // Keep tray available briefly; exit only if user uses tray Exit
                                    }
                                }
                                catch { }
                            });
                        };
                        return;
                    }
                }
                Process.Start(new ProcessStartInfo(_baseUrl) { UseShellExecute = true });
            }
            catch (Exception ex)
            {
                MessageBox.Show("Unable to launch DotMelo window: " + ex.Message, "DotMelo Desktop", MessageBoxButtons.OK, MessageBoxIcon.Error);
            }
        }

        private static string FindBrowserExe(string[] paths)
        {
            foreach (var p in paths)
            {
                if (!string.IsNullOrEmpty(p) && File.Exists(p)) return p;
            }
            return null;
        }

        private static void StartHttpServer()
        {
            _listener = new HttpListener();
            _listener.Prefixes.Add(_baseUrl);
            _listener.Start();
            var t = new Thread(AcceptLoop) { IsBackground = true };
            t.Start();
        }

        private static void AcceptLoop()
        {
            while (_listener != null && _listener.IsListening)
            {
                try
                {
                    var ctx = _listener.GetContext();
                    ThreadPool.QueueUserWorkItem(_ => HandleRequest(ctx));
                }
                catch
                {
                    break;
                }
            }
        }

        private static void HandleRequest(HttpListenerContext ctx)
        {
            var req = ctx.Request;
            var res = ctx.Response;
            try
            {
                string path = (req.Url != null ? req.Url.AbsolutePath : "/").ToLowerInvariant();
                if (path == "/" || path == "/player.html" || path == "/index.html")
                {
                    SendEmbeddedResource(res, "player.html", "text/html; charset=utf-8");
                    return;
                }
                if (path == "/icon.png")
                {
                    SendEmbeddedResource(res, "icon.png", "image/png");
                    return;
                }
                if (path == "/api/ping")
                {
                    SendJson(res, "{\"ok\":true,\"platform\":\"windows\",\"version\":\"1.1.0\"}");
                    return;
                }
                if (path == "/api/search")
                {
                    string q = req.QueryString["q"] ?? "Trending Hindi Songs";
                    var list = SearchJioSaavn(q, 24);
                    SendJson(res, Json.Serialize(list));
                    return;
                }
                if (path == "/api/resolve")
                {
                    string title = req.QueryString["title"] ?? "";
                    string artist = req.QueryString["artist"] ?? "";
                    var list = SearchJioSaavn((title + " " + artist).Trim(), 3);
                    if (list.Count > 0)
                    {
                        SendJson(res, Json.Serialize(list[0]));
                    }
                    else
                    {
                        SendJson(res, "{}");
                    }
                    return;
                }
                if (path == "/api/ytid")
                {
                    string q = req.QueryString["q"] ?? "";
                    string vid = FindYoutubeVideoId(q);
                    SendJson(res, Json.Serialize(new Dictionary<string, string> { { "videoId", vid } }));
                    return;
                }
                if (path == "/api/stream")
                {
                    string url = req.QueryString["url"] ?? "";
                    ProxyMediaStream(req, res, url);
                    return;
                }

                res.StatusCode = 404;
                res.Close();
            }
            catch
            {
                try { res.StatusCode = 500; res.Close(); } catch { }
            }
        }

        private static void SendEmbeddedResource(HttpListenerResponse res, string resName, string contentType)
        {
            using (var s = Assembly.GetExecutingAssembly().GetManifestResourceStream(resName))
            {
                if (s == null)
                {
                    res.StatusCode = 404;
                    res.Close();
                    return;
                }
                res.ContentType = contentType;
                res.StatusCode = 200;
                s.CopyTo(res.OutputStream);
                res.Close();
            }
        }

        private static void SendJson(HttpListenerResponse res, string json)
        {
            byte[] data = Encoding.UTF8.GetBytes(json);
            res.ContentType = "application/json; charset=utf-8";
            res.AddHeader("Access-Control-Allow-Origin", "*");
            res.ContentLength64 = data.Length;
            res.StatusCode = 200;
            res.OutputStream.Write(data, 0, data.Length);
            res.Close();
        }

        private static string HttpGetText(string url)
        {
            var r = (HttpWebRequest)WebRequest.Create(url);
            r.Method = "GET";
            r.UserAgent = ChromeUa;
            r.Timeout = 10000;
            using (var resp = (HttpWebResponse)r.GetResponse())
            using (var sr = new StreamReader(resp.GetResponseStream(), Encoding.UTF8))
            {
                return sr.ReadToEnd();
            }
        }

        private static List<Dictionary<string, object>> SearchJioSaavn(string query, int limit)
        {
            var results = new List<Dictionary<string, object>>();
            try
            {
                string apiUrl = "https://www.jiosaavn.com/api.php?__call=search.getResults&_format=json&_marker=0&api_version=4&ctx=web6dot0&n=" +
                    limit + "&q=" + Uri.EscapeDataString(query);
                string raw = HttpGetText(apiUrl);
                var root = Json.DeserializeObject(raw) as Dictionary<string, object>;
                if (root != null && root.ContainsKey("results"))
                {
                    var arr = root["results"] as ArrayList;
                    if (arr != null)
                    {
                        foreach (var itemObj in arr)
                        {
                            var o = itemObj as Dictionary<string, object>;
                            if (o == null) continue;
                            var parsed = ParseSaavnSong(o);
                            if (parsed != null) results.Add(parsed);
                        }
                    }
                }
            }
            catch { }

            if (results.Count < 4)
            {
                try
                {
                    string audUrl = "https://api.audius.co/v1/tracks/search?query=" + Uri.EscapeDataString(query) + "&app_name=DotMelo&limit=10";
                    string rawA = HttpGetText(audUrl);
                    var aRoot = Json.DeserializeObject(rawA) as Dictionary<string, object>;
                    var arrA = aRoot != null && aRoot.ContainsKey("data") ? aRoot["data"] as ArrayList : null;
                    if (arrA != null)
                    {
                        foreach (var objA in arrA)
                        {
                            var d = objA as Dictionary<string, object>;
                            if (d == null) continue;
                            string id = Convert.ToString(d.ContainsKey("id") ? d["id"] : "");
                            string title = Convert.ToString(d.ContainsKey("title") ? d["title"] : "");
                            if (string.IsNullOrEmpty(id) || string.IsNullOrEmpty(title)) continue;
                            var uObj = d.ContainsKey("user") ? d["user"] as Dictionary<string, object> : null;
                            string artist = uObj != null && uObj.ContainsKey("name") ? Convert.ToString(uObj["name"]) : "Audius Artist";
                            var artObj = d.ContainsKey("artwork") ? d["artwork"] as Dictionary<string, object> : null;
                            string img = artObj != null && artObj.ContainsKey("480x480") ? Convert.ToString(artObj["480x480"]) : "";
                            int dur = d.ContainsKey("duration") ? Convert.ToInt32(d["duration"]) : 0;
                            results.Add(new Dictionary<string, object>
                            {
                                { "id", "au_" + id },
                                { "title", title },
                                { "artist", artist },
                                { "album", "Audius HD" },
                                { "dur", dur },
                                { "img", img },
                                { "streamUrl", "https://api.audius.co/v1/tracks/" + id + "/stream?app_name=DotMelo" },
                                { "stag", "AUDIUS MP3" }
                            });
                        }
                    }
                }
                catch { }
            }
            return results;
        }

        private static Dictionary<string, object> ParseSaavnSong(Dictionary<string, object> o)
        {
            string id = o.ContainsKey("id") ? Convert.ToString(o["id"]) : "";
            string title = DecodeHtml(o.ContainsKey("title") ? Convert.ToString(o["title"]) : "");
            if (string.IsNullOrWhiteSpace(id) || string.IsNullOrWhiteSpace(title)) return null;

            var more = o.ContainsKey("more_info") ? o["more_info"] as Dictionary<string, object> : null;
            string encUrl = more != null && more.ContainsKey("encrypted_media_url")
                ? Convert.ToString(more["encrypted_media_url"])
                : (o.ContainsKey("encrypted_media_url") ? Convert.ToString(o["encrypted_media_url"]) : "");

            string url96 = DecodeSaavnUrl(encUrl);
            if (string.IsNullOrEmpty(url96)) return null;
            string url320 = url96.Contains("_96.") ? url96.Replace("_96.", "_320.") : url96;

            string artist = "";
            if (more != null && more.ContainsKey("artistMap"))
            {
                var am = more["artistMap"] as Dictionary<string, object>;
                if (am != null && am.ContainsKey("primary_artists"))
                {
                    var pa = am["primary_artists"] as ArrayList;
                    if (pa != null)
                    {
                        var names = new List<string>();
                        foreach (var a in pa)
                        {
                            var ad = a as Dictionary<string, object>;
                            if (ad != null && ad.ContainsKey("name"))
                            {
                                string n = DecodeHtml(Convert.ToString(ad["name"]));
                                if (!string.IsNullOrWhiteSpace(n) && !names.Contains(n)) names.Add(n);
                                if (names.Count >= 3) break;
                            }
                        }
                        artist = string.Join(", ", names);
                    }
                }
            }
            if (string.IsNullOrWhiteSpace(artist))
            {
                artist = DecodeHtml(o.ContainsKey("subtitle") ? Convert.ToString(o["subtitle"]) : "Artist");
            }
            string album = DecodeHtml(more != null && more.ContainsKey("album") ? Convert.ToString(more["album"]) : "");
            int dur = 0;
            if (more != null && more.ContainsKey("duration")) int.TryParse(Convert.ToString(more["duration"]), out dur);
            string img = (o.ContainsKey("image") ? Convert.ToString(o["image"]) : "").Replace("http://", "https://").Replace("150x150", "500x500").Replace("50x50", "500x500");

            return new Dictionary<string, object>
            {
                { "id", id },
                { "title", title },
                { "artist", artist },
                { "album", album },
                { "dur", dur },
                { "img", img },
                { "streamUrl", url320 },
                { "stag", "320KBPS" }
            };
        }

        private static string DecodeSaavnUrl(string encrypted)
        {
            if (string.IsNullOrWhiteSpace(encrypted)) return "";
            try
            {
                byte[] cipherBytes = Convert.FromBase64String(encrypted.Trim());
                using (var des = new DESCryptoServiceProvider())
                {
                    des.Mode = CipherMode.ECB;
                    des.Padding = PaddingMode.PKCS7;
                    des.Key = Encoding.ASCII.GetBytes(DesKey);
                    using (var dec = des.CreateDecryptor())
                    {
                        byte[] plain = dec.TransformFinalBlock(cipherBytes, 0, cipherBytes.Length);
                        return Encoding.UTF8.GetString(plain).Trim().Replace("http://", "https://");
                    }
                }
            }
            catch
            {
                return "";
            }
        }

        private static string FindYoutubeVideoId(string query)
        {
            if (string.IsNullOrWhiteSpace(query)) return "";
            try
            {
                string html = HttpGetText("https://www.youtube.com/results?search_query=" + Uri.EscapeDataString(query));
                var m = Regex.Match(html, "\"videoId\":\"([A-Za-z0-9_-]{11})\"");
                if (m.Success) return m.Groups[1].Value;
            }
            catch { }
            return "";
        }

        private static void ProxyMediaStream(HttpListenerRequest clientReq, HttpListenerResponse clientRes, string targetUrl)
        {
            if (string.IsNullOrWhiteSpace(targetUrl) || (!targetUrl.StartsWith("https://") && !targetUrl.StartsWith("http://")))
            {
                clientRes.StatusCode = 400;
                clientRes.Close();
                return;
            }
            var wr = (HttpWebRequest)WebRequest.Create(targetUrl);
            wr.Method = "GET";
            wr.UserAgent = ChromeUa;
            wr.Referer = "https://www.jiosaavn.com/";
            wr.Timeout = 15000;
            string range = clientReq.Headers["Range"];
            if (!string.IsNullOrEmpty(range))
            {
                var m = Regex.Match(range, @"bytes=(\d+)-(\d*)");
                if (m.Success)
                {
                    long from = long.Parse(m.Groups[1].Value);
                    if (!string.IsNullOrEmpty(m.Groups[2].Value)) wr.AddRange(from, long.Parse(m.Groups[2].Value));
                    else wr.AddRange(from);
                }
            }
            try
            {
                using (var upstream = (HttpWebResponse)wr.GetResponse())
                {
                    clientRes.StatusCode = (int)upstream.StatusCode;
                    clientRes.ContentType = upstream.ContentType ?? "audio/mp4";
                    if (upstream.ContentLength > 0) clientRes.ContentLength64 = upstream.ContentLength;
                    string acceptRanges = upstream.Headers["Accept-Ranges"];
                    if (!string.IsNullOrEmpty(acceptRanges)) clientRes.AddHeader("Accept-Ranges", acceptRanges);
                    string contentRange = upstream.Headers["Content-Range"];
                    if (!string.IsNullOrEmpty(contentRange)) clientRes.AddHeader("Content-Range", contentRange);
                    clientRes.AddHeader("Access-Control-Allow-Origin", "*");
                    using (var us = upstream.GetResponseStream())
                    {
                        us.CopyTo(clientRes.OutputStream);
                    }
                }
            }
            catch
            {
                clientRes.StatusCode = 502;
            }
            finally
            {
                try { clientRes.Close(); } catch { }
            }
        }

        private static string DecodeHtml(string s)
        {
            if (string.IsNullOrEmpty(s)) return "";
            return WebUtility.HtmlDecode(s).Trim();
        }

        private static void Shutdown()
        {
            try { _tray.Visible = false; _tray.Dispose(); } catch { }
            try { _listener.Stop(); _listener.Close(); } catch { }
            try { if (_appProc != null && !_appProc.HasExited) _appProc.Kill(); } catch { }
            Application.Exit();
        }
    }
}
