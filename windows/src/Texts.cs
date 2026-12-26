using System;
using System.Collections.Generic;
using System.Globalization;

namespace PrismPC
{
    /// <summary>The few texts Windows itself shows for Prism (tray, file windows, sign-in page). The page sends its language with win.lang.</summary>
    static class Texts
    {
        static string lang = Of(CultureInfo.CurrentUICulture.TwoLetterISOLanguageName);

        static readonly Dictionary<string, string[]> All = new Dictionary<string, string[]>
        {
            { "프리즘", new[] { "Prism", "プリズム" } },
            { "프리즘 · 오버라이드 대기 중", new[] { "Prism · Waiting for Override", "プリズム · オーバーライド待機中" } },
            { "프리즘 열기", new[] { "Open Prism", "プリズムを開く" } },
            { "끝내기", new[] { "Quit", "終了" } },
            { "음악 폴더 선택", new[] { "Choose a music folder", "音楽フォルダを選択" } },
            { "커버 이미지 선택", new[] { "Choose a cover picture", "カバー画像を選択" } },
            { "백업 파일 저장", new[] { "Save the backup", "バックアップを保存" } },
            { "백업 파일에서 복원", new[] { "Restore from a backup", "バックアップから復元" } },
            { "M3U / M3U8 플레이리스트 가져오기", new[] { "Import an M3U / M3U8 playlist", "M3U / M3U8プレイリストを読み込む" } },
            { "M3U8 플레이리스트 내보내기", new[] { "Export as an M3U8 playlist", "M3U8プレイリストを書き出す" } },
            { "로컬 가사 파일 선택", new[] { "Choose a lyrics file", "歌詞ファイルを選択" } },
            { "가사 이미지 저장", new[] { "Save the lyrics picture", "歌詞の画像を保存" } },
            { "이미지", new[] { "Pictures", "画像" } },
            { "모든 파일", new[] { "All files", "すべてのファイル" } },
            { "프리즘 백업", new[] { "Prism backup", "プリズムのバックアップ" } },
            { "플레이리스트", new[] { "Playlists", "プレイリスト" } },
            { "M3U8 플레이리스트", new[] { "M3U8 playlist", "M3U8プレイリスト" } },
            { "M3U 플레이리스트", new[] { "M3U playlist", "M3Uプレイリスト" } },
            { "가사 파일", new[] { "Lyrics files", "歌詞ファイル" } },
            { "로그인 완료", new[] { "I’m signed in", "ログイン完了" } },
            { "저장", new[] { "Save", "保存" } },
            { "YouTube Music · Google 로그인", new[] { "YouTube Music · Google sign-in", "YouTube Music · Googleログイン" } },
            { "연결 완료", new[] { "Connected", "接続しました" } },
            { "Spotify 연결 완료", new[] { "Spotify connected", "Spotifyに接続しました" } },
            { "TIDAL 연결 완료", new[] { "TIDAL connected", "TIDALに接続しました" } },
            { "이 탭을 닫고 프리즘 앱으로 돌아가세요.", new[] { "Close this tab and go back to Prism.", "このタブを閉じて、プリズムに戻ってください。" } },
            { "이 PC", new[] { "This PC", "このPC" } },
            { "프리즘 시작 오류", new[] { "Prism couldn’t start", "プリズムを起動できませんでした" } },
            { "WebView2 초기화 실패: ", new[] { "WebView2 couldn’t start: ", "WebView2を開始できませんでした: " } },
        };

        static string Of(string code) { return code == "ko" || code == "ja" ? code : "en"; }

        public static void Use(string code) { lang = Of(code); }

        public static string T(string korean)
        {
            string[] own;
            return lang != "ko" && All.TryGetValue(korean, out own) ? own[lang == "ja" ? 1 : 0] : korean;
        }
    }
}
