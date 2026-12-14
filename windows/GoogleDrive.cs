using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.IO;
using System.Linq;
using System.Net;
using System.Net.Http;
using System.Net.Http.Headers;
using System.Net.Sockets;
using System.Security.Cryptography;
using System.Text;
using System.Threading;
using System.Web.Script.Serialization;

namespace OpenNote.Windows
{
    internal sealed class DriveSignIn
    {
        private const string Scope = "https://www.googleapis.com/auth/drive.file";
        private static readonly HttpClient Http = new HttpClient { Timeout = TimeSpan.FromSeconds(30) };
        private readonly string path;
        private Dictionary<string, object> session;
        private string access;
        private DateTime expires;

        public DriveSignIn(string directory)
        {
            path = Path.Combine(directory, "drive-auth.dat");
            if (File.Exists(path))
            {
                try { session = Json(Encoding.UTF8.GetString(ProtectedData.Unprotect(File.ReadAllBytes(path), null, DataProtectionScope.CurrentUser))); }
                catch (IOException) { }
                catch (CryptographicException) { }
                catch (ArgumentException) { }
                catch (InvalidOperationException) { }
            }
        }

        public bool Connected { get { return session != null; } }

        internal static Dictionary<string, object> DesktopClient(string json)
        {
            object entry;
            var config = Json(json);
            if (config == null || !config.TryGetValue("installed", out entry) || !(entry is Dictionary<string, object>))
                throw new InvalidDataException("Download an OAuth client JSON of type Desktop app from the Google Cloud project used by the tablets.");
            var client = (Dictionary<string, object>)entry;
            if (!Value(client, "client_id").EndsWith(".apps.googleusercontent.com", StringComparison.Ordinal))
                throw new InvalidDataException("The Desktop OAuth client configuration is incomplete.");
            object redirects;
            if (!client.TryGetValue("redirect_uris", out redirects) || redirects is string ||
                !(redirects is System.Collections.IEnumerable) ||
                !((System.Collections.IEnumerable)redirects).Cast<object>().OfType<string>().Any(IsLoopbackRedirect))
                throw new InvalidDataException("This file does not allow a desktop sign-in. In Google Auth Platform > Clients, download the JSON for a Desktop app client in the tablet's project, then choose that file.");
            return client;
        }

        private static bool IsLoopbackRedirect(string value)
        {
            Uri uri;
            return Uri.TryCreate(value, UriKind.Absolute, out uri) && uri.Scheme == Uri.UriSchemeHttp &&
                uri.IsLoopback && uri.UserInfo.Length == 0;
        }

        public void Connect(string credentialsPath, CancellationToken cancellation)
        {
            if (new FileInfo(credentialsPath).Length > 65536) throw new InvalidDataException("Choose a Google Desktop OAuth client JSON file.");
            var client = DesktopClient(File.ReadAllText(credentialsPath));
            var id = Value(client, "client_id");
            var secret = Value(client, "client_secret");

            cancellation.ThrowIfCancellationRequested();
            var state = RandomToken();
            var verifier = RandomToken();
            string challenge;
            using (var sha = SHA256.Create()) challenge = Base64Url(sha.ComputeHash(Encoding.ASCII.GetBytes(verifier)));
            var listener = new TcpListener(IPAddress.Loopback, 0);
            listener.Start();
            string code;
            string redirect = "http://127.0.0.1:" + ((IPEndPoint)listener.LocalEndpoint).Port + "/oauth";
            try
            {
                var fields = new Dictionary<string, string> {
                    { "client_id", id }, { "response_type", "code" }, { "redirect_uri", redirect }, { "scope", Scope },
                    { "state", state }, { "code_challenge", challenge }, { "code_challenge_method", "S256" },
                    { "access_type", "offline" }, { "prompt", "select_account consent" }
                };
                var url = "https://accounts.google.com/o/oauth2/v2/auth?" + String.Join("&",
                    fields.Select(item => Uri.EscapeDataString(item.Key) + "=" + Uri.EscapeDataString(item.Value)));
                Process.Start(new ProcessStartInfo(url) { UseShellExecute = true });
                code = ReceiveCode(listener, state, cancellation);
            }
            finally { listener.Stop(); }
            cancellation.ThrowIfCancellationRequested();
            var response = Token(new Dictionary<string, string> {
                { "client_id", id }, { "client_secret", secret }, { "code", code },
                { "redirect_uri", redirect }, { "grant_type", "authorization_code" }, { "code_verifier", verifier }
            });
            var refresh = Value(response, "refresh_token");
            if (String.IsNullOrEmpty(refresh)) throw new IOException("Google did not grant offline access. Connect again to enable sync.");
            cancellation.ThrowIfCancellationRequested();
            var next = new Dictionary<string, object> { { "client_id", id }, { "client_secret", secret }, { "refresh_token", refresh } };
            Directory.CreateDirectory(Path.GetDirectoryName(path));
            var protectedBytes = ProtectedData.Protect(Encoding.UTF8.GetBytes(new JavaScriptSerializer().Serialize(next)),
                null, DataProtectionScope.CurrentUser);
            var temp = path + ".tmp";
            try
            {
                File.WriteAllBytes(temp, protectedBytes);
                if (File.Exists(path)) File.Replace(temp, path, null);
                else File.Move(temp, path);
            }
            finally { if (File.Exists(temp)) File.Delete(temp); }
            session = next;
            SetAccess(response);
        }

        public void Disconnect()
        {
            if (File.Exists(path)) File.Delete(path);
            session = null;
            access = null;
        }

        public string AccessToken()
        {
            if (session == null) throw new InvalidOperationException("Connect Google Drive first.");
            if (access == null || expires <= DateTime.UtcNow)
                SetAccess(Token(new Dictionary<string, string> {
                    { "client_id", Value(session, "client_id") }, { "client_secret", Value(session, "client_secret") },
                    { "refresh_token", Value(session, "refresh_token") }, { "grant_type", "refresh_token" }
                }));
            return access;
        }

        public void InvalidateAccess() { access = null; }

        private void SetAccess(Dictionary<string, object> response)
        {
            access = Value(response, "access_token");
            if (String.IsNullOrEmpty(access)) throw new IOException("Google did not issue a Drive access token.");
            int seconds;
            if (!Int32.TryParse(Value(response, "expires_in"), out seconds)) seconds = 600;
            expires = DateTime.UtcNow.AddSeconds(Math.Max(0, seconds - 60));
        }

        private static Dictionary<string, object> Token(Dictionary<string, string> fields)
        {
            if (fields.ContainsKey("client_secret") && String.IsNullOrEmpty(fields["client_secret"]))
                fields.Remove("client_secret");
            using (var body = new FormUrlEncodedContent(fields))
            using (var response = Http.PostAsync("https://oauth2.googleapis.com/token", body).GetAwaiter().GetResult())
            {
                var payload = response.Content.ReadAsStringAsync().GetAwaiter().GetResult();
                if (!response.IsSuccessStatusCode)
                {
                    if (!fields.ContainsKey("client_secret") &&
                        payload.IndexOf("client_secret", StringComparison.OrdinalIgnoreCase) >= 0)
                        throw new IOException("Google requires a client secret for this Desktop OAuth client. Use a newly downloaded client JSON that contains it.");
                    throw new IOException("Google authorization failed (" + (int)response.StatusCode + "). Reconnect Google Drive if access expired.");
                }
                return Json(payload);
            }
        }

        private static string ReceiveCode(TcpListener listener, string state, CancellationToken cancellation)
        {
            var timeout = Stopwatch.StartNew();
            while (timeout.Elapsed < TimeSpan.FromMinutes(3))
            {
                cancellation.ThrowIfCancellationRequested();
                if (!listener.Pending()) { Thread.Sleep(100); continue; }
                using (var client = listener.AcceptTcpClient())
                using (var stream = client.GetStream())
                {
                    client.ReceiveTimeout = 1200;
                    var request = new StringBuilder();
                    var reading = Stopwatch.StartNew();
                    try
                    {
                        for (var i = 0; i < 8192 && reading.ElapsedMilliseconds < 3000; i++)
                        {
                            var value = stream.ReadByte();
                            if (value < 0 || value == '\n') break;
                            request.Append((char)value);
                        }
                    }
                    catch (IOException) { continue; }
                    var parts = request.ToString().Split(' ');
                    if (parts.Length != 3 || parts[0] != "GET" || !parts[1].StartsWith("/oauth?", StringComparison.Ordinal)) continue;
                    var query = System.Web.HttpUtility.ParseQueryString(parts[1].Substring(7));
                    if (query["state"] != state) continue;
                    var code = query["code"];
                    var message = String.IsNullOrEmpty(code) ? "Authorization was cancelled." : "Return to OpenNote to finish connecting.";
                    var text = Encoding.UTF8.GetBytes("<!doctype html><meta charset=utf-8><title>OpenNote</title><p>" + message + "</p>");
                    var header = Encoding.ASCII.GetBytes("HTTP/1.1 200 OK\r\nContent-Type: text/html; charset=utf-8\r\nConnection: close\r\nContent-Length: " + text.Length + "\r\n\r\n");
                    try { stream.Write(header, 0, header.Length); stream.Write(text, 0, text.Length); }
                    catch (IOException) { }
                    if (String.IsNullOrEmpty(code)) throw new IOException("Google authorization was cancelled.");
                    return code;
                }
            }
            throw new TimeoutException("Google sign-in timed out.");
        }

        private static string RandomToken()
        {
            var bytes = new byte[32];
            using (var random = RandomNumberGenerator.Create()) random.GetBytes(bytes);
            return Base64Url(bytes);
        }

        private static string Base64Url(byte[] bytes) { return Convert.ToBase64String(bytes).TrimEnd('=').Replace('+', '-').Replace('/', '_'); }
        internal static Dictionary<string, object> Json(string value) { return new JavaScriptSerializer().Deserialize<Dictionary<string, object>>(value); }
        internal static string Value(Dictionary<string, object> values, string key)
        {
            object value;
            return values.TryGetValue(key, out value) ? Convert.ToString(value, System.Globalization.CultureInfo.InvariantCulture) : "";
        }
    }

    internal sealed class GoogleDrive
    {
        private const string Api = "https://www.googleapis.com/drive/v3";
        private const string Upload = "https://www.googleapis.com/upload/drive/v3";
        private const string OutboxType = "application/x-opennote-windows";
        private static readonly HttpClient Http = new HttpClient { Timeout = TimeSpan.FromSeconds(75) };
        private readonly DriveSignIn signIn;

        public GoogleDrive(DriveSignIn signIn) { this.signIn = signIn; }

        public string Account()
        {
            var metadata = ReadJson(Api + "/about?fields=user(permissionId)");
            var account = DriveSignIn.Value((Dictionary<string, object>)metadata["user"], "permissionId");
            if (String.IsNullOrEmpty(account)) throw new IOException("Could not identify the Google Drive account.");
            return account;
        }

        public TabletLibrary ReadTabletLibrary()
        {
            var file = Find("OpenNote-library.onlb", "application/octet-stream");
            if (file == null)
                throw new IOException("No tablet library is visible to this Google account and OAuth project. Connect the same account and use the Desktop client for the tablet's Google Cloud project.");
            var bytes = Send(HttpMethod.Get, Api + "/files/" + Uri.EscapeDataString(file) + "?alt=media", null, 257 * 1024 * 1024);
            return bytes.Length > 0 && bytes[0] == (byte)'{'
                ? TabletNotebook.ReadChunked(bytes, id => Send(HttpMethod.Get,
                    Api + "/files/" + Uri.EscapeDataString(id) + "?alt=media", null, 32 * 1024 * 1024))
                : TabletNotebook.Read(bytes);
        }

        public void Publish(string device, byte[] data)
        {
            var name = "OpenNote-windows-" + Guid.ParseExact(device, "N").ToString("N") + ".onwx";
            var file = Find(name, OutboxType);
            if (file == null)
            {
                var metadata = new JavaScriptSerializer().Serialize(new Dictionary<string, string> { { "name", name }, { "mimeType", OutboxType } });
                var boundary = "opennote_" + Guid.NewGuid().ToString("N");
                var start = Encoding.UTF8.GetBytes("--" + boundary + "\r\nContent-Type: application/json; charset=UTF-8\r\n\r\n" +
                    metadata + "\r\n--" + boundary + "\r\nContent-Type: " + OutboxType + "\r\n\r\n");
                var end = Encoding.ASCII.GetBytes("\r\n--" + boundary + "--\r\n");
                var bytes = new byte[start.Length + data.Length + end.Length];
                Buffer.BlockCopy(start, 0, bytes, 0, start.Length);
                Buffer.BlockCopy(data, 0, bytes, start.Length, data.Length);
                Buffer.BlockCopy(end, 0, bytes, start.Length + data.Length, end.Length);
                using (var body = new ByteArrayContent(bytes))
                {
                    body.Headers.ContentType = MediaTypeHeaderValue.Parse("multipart/related; boundary=" + boundary);
                    Send(HttpMethod.Post, Upload + "/files?uploadType=multipart&fields=id", body, 65536);
                }
            }
            else
            {
                using (var body = new ByteArrayContent(data))
                {
                    body.Headers.ContentType = new MediaTypeHeaderValue(OutboxType);
                    Send(new HttpMethod("PATCH"), Upload + "/files/" + Uri.EscapeDataString(file) + "?uploadType=media&fields=id", body, 65536);
                }
            }
        }

        public List<Page> ReadPreview(TabletBook book)
        {
            string key;
            using (var sha = SHA256.Create())
                key = String.Concat(sha.ComputeHash(Encoding.UTF8.GetBytes(book.Id)).Select(value => value.ToString("x2")));
            var name = "OpenNote-preview-" + key + "-" + book.Modified.ToString(System.Globalization.CultureInfo.InvariantCulture) + ".zip";
            var file = Find(name, "application/zip");
            if (file == null) return null;
            var bytes = Send(HttpMethod.Get, Api + "/files/" + Uri.EscapeDataString(file) + "?alt=media", null, 32 * 1024 * 1024);
            using (var stream = new MemoryStream(bytes)) return PageImport.ReadArchive(stream);
        }

        private string Find(string name, string mime)
        {
            var query = Uri.EscapeDataString("name='" + name + "' and mimeType='" + mime + "' and trashed=false");
            var result = ReadJson(Api + "/files?q=" + query + "&fields=files(id,createdTime)&orderBy=createdTime&pageSize=100");
            var files = (System.Collections.IEnumerable)result["files"];
            return files.Cast<Dictionary<string, object>>().OrderBy(item => DriveSignIn.Value(item, "createdTime"), StringComparer.Ordinal)
                .ThenBy(item => DriveSignIn.Value(item, "id"), StringComparer.Ordinal)
                .Select(item => DriveSignIn.Value(item, "id")).FirstOrDefault();
        }

        private Dictionary<string, object> ReadJson(string url)
        {
            return DriveSignIn.Json(Encoding.UTF8.GetString(Send(HttpMethod.Get, url, null, 1024 * 1024)));
        }

        private byte[] Send(HttpMethod method, string url, HttpContent body, int limit)
        {
            using (var timeout = new CancellationTokenSource(TimeSpan.FromSeconds(75)))
            using (var request = new HttpRequestMessage(method, url))
            {
                request.Headers.Authorization = new AuthenticationHeaderValue("Bearer", signIn.AccessToken());
                request.Content = body;
                using (var response = Http.SendAsync(request, HttpCompletionOption.ResponseHeadersRead, timeout.Token).GetAwaiter().GetResult())
                {
                    if (response.StatusCode == HttpStatusCode.Unauthorized) signIn.InvalidateAccess();
                    if (!response.IsSuccessStatusCode) throw new IOException("Google Drive request failed (" + (int)response.StatusCode + ").");
                    if (response.Content.Headers.ContentLength > limit) throw new IOException("The Drive file is too large.");
                    using (var input = response.Content.ReadAsStreamAsync().GetAwaiter().GetResult())
                    using (var output = new MemoryStream())
                    {
                        var buffer = new byte[65536];
                        int size;
                        while ((size = input.ReadAsync(buffer, 0, buffer.Length, timeout.Token).GetAwaiter().GetResult()) > 0)
                        {
                            if (output.Length + size > limit) throw new IOException("The Drive file is too large.");
                            output.Write(buffer, 0, size);
                        }
                        return output.ToArray();
                    }
                }
            }
        }
    }
}
