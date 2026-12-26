'use strict';
/** The few texts the program itself shows (tray, file windows, sign-in page). The page sends its language with win.lang. */
const TEXTS = {
  '프리즘': ['Prism', 'プリズム'],
  '프리즘 · 오버라이드 대기 중': ['Prism · Waiting for Override', 'プリズム · オーバーライド待機中'],
  '프리즘 열기': ['Open Prism', 'プリズムを開く'],
  '끝내기': ['Quit', '終了'],
  '음악 폴더 선택': ['Choose a music folder', '音楽フォルダを選択'],
  '커버 이미지 선택': ['Choose a cover picture', 'カバー画像を選択'],
  '백업 파일 저장': ['Save the backup', 'バックアップを保存'],
  '백업 파일에서 복원': ['Restore from a backup', 'バックアップから復元'],
  'M3U / M3U8 플레이리스트 가져오기': ['Import an M3U / M3U8 playlist', 'M3U / M3U8プレイリストを読み込む'],
  'M3U8 플레이리스트 내보내기': ['Export as an M3U8 playlist', 'M3U8プレイリストを書き出す'],
  '로컬 가사 파일 선택': ['Choose a lyrics file', '歌詞ファイルを選択'],
  '가사 이미지 저장': ['Save the lyrics picture', '歌詞の画像を保存'],
  '이미지': ['Pictures', '画像'],
  '모든 파일': ['All files', 'すべてのファイル'],
  '프리즘 백업': ['Prism backup', 'プリズムのバックアップ'],
  '플레이리스트': ['Playlists', 'プレイリスト'],
  'M3U8 플레이리스트': ['M3U8 playlist', 'M3U8プレイリスト'],
  'M3U 플레이리스트': ['M3U playlist', 'M3Uプレイリスト'],
  '가사 파일': ['Lyrics files', '歌詞ファイル'],
  '로그인 완료': ['I’m signed in', 'ログイン完了'],
  '저장': ['Save', '保存'],
  'YouTube Music · Google 로그인': ['YouTube Music · Google sign-in', 'YouTube Music · Googleログイン'],
  '연결 완료': ['Connected', '接続しました'],
  'Spotify 연결 완료': ['Spotify connected', 'Spotifyに接続しました'],
  'TIDAL 연결 완료': ['TIDAL connected', 'TIDALに接続しました'],
  '이 탭을 닫고 프리즘 앱으로 돌아가세요.': ['Close this tab and go back to Prism.', 'このタブを閉じて、プリズムに戻ってください。'],
  '이 PC': ['This PC', 'このPC'],
  '헤드폰': ['Headphones', 'ヘッドホン'],
  '헤드셋': ['Headset', 'ヘッドセット'],
};
const of = (code) => (code === 'ko' || code === 'ja' ? code : 'en');
let lang = of((process.env.LC_ALL || process.env.LC_MESSAGES || process.env.LANG || '').slice(0, 2));

module.exports = {
  use(code) { lang = of(code); },
  T(korean) { return lang !== 'ko' && TEXTS[korean] ? TEXTS[korean][lang === 'ja' ? 1 : 0] : korean; },
};
