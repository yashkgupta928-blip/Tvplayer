uniffi::setup_scaffolding!();

use serde_json::Value;
use std::{collections::HashMap, sync::Mutex};

#[derive(Debug, uniffi::Error)]
#[uniffi(flat_error)]
pub enum CoreError { Tmdb(String) }
impl std::fmt::Display for CoreError {
    fn fmt(&self, f: &mut std::fmt::Formatter) -> std::fmt::Result {
        let CoreError::Tmdb(m) = self;
        f.write_str(m)
    }
}
impl std::error::Error for CoreError {}


#[derive(uniffi::Record, Debug)]
pub struct Parsed { pub title: String, pub year: Option<u32>, pub is_tv: bool, pub season: u32, pub episode: u32 }

#[derive(uniffi::Record)]
pub struct MediaInfo { pub title: String, pub overview: String, pub poster_url: Option<String>, pub backdrop_url: Option<String>, pub episode_title: String }

fn num(s: &str) -> Option<u32> {
    if s.is_empty() || s.len() > 4 || !s.bytes().all(|b| b.is_ascii_digit()) { None } else { s.parse().ok() }
}
fn words(s: &str) -> Vec<String> {
    let mut depth = 0;
    let clean: String = s.chars().map(|c| match c {
        '[' => { depth += 1; ' ' }
        ']' => { depth -= 1; ' ' }
        _ if depth > 0 => ' ',
        c => c,
    }).collect();
    let mut w: Vec<String> = clean.split(|c: char| " ._-(),".contains(c)).filter(|t| !t.is_empty()).map(String::from).collect();
    if w.first().map_or(false, |t| t.eq_ignore_ascii_case("www")) { w.drain(..w.len().min(3)); }
    w
}
fn season_dir(d: &str) -> Option<u32> {
    let d = d.to_ascii_lowercase().replace([' ', '_', '-', '.'], "");
    num(d.strip_prefix("season").or_else(|| d.strip_prefix('s'))?)
}
fn episode_at(t: &[String], i: usize) -> Option<(u32, u32)> {
    let a = t[i].as_str();
    let at = |n: usize| t.get(i + n).map(String::as_str).unwrap_or("");
    if let Some(r) = a.strip_prefix('s') {
        if let Some((s, e)) = r.split_once('e') {
            if let (Some(s), Some(e)) = (num(s), e.split('e').next().and_then(num)) { return Some((s, e)); }
        }
        if let (Some(s), Some(e)) = (num(r), at(1).strip_prefix('e').and_then(num)) { return Some((s, e)); }
    }
    if let Some((s, e)) = a.split_once('x') {
        if s.len() <= 2 && e.len() == 2 { if let (Some(s), Some(e)) = (num(s), num(e)) { return Some((s, e)); } }
    }
    if a == "season" && (at(2) == "episode" || at(2) == "ep") { return Some((num(at(1))?, num(at(3))?)); }
    if a == "episode" || a == "ep" { return num(at(1)).map(|e| (1, e)); }
    let e = a.strip_prefix("ep").or_else(|| a.strip_prefix('e'))?;
    if e.len() < 2 { return None; }
    num(e).map(|e| (1, e))
}

#[uniffi::export]
pub fn parse_name(file_name: String, folder: String) -> Parsed {
    let stem = file_name.rsplit_once('.').map_or(file_name.as_str(), |x| x.0);
    let t = words(stem);
    let low: Vec<String> = t.iter().map(|x| x.to_ascii_lowercase()).collect();
    let dirs: Vec<&str> = folder.split('/').filter(|d| !d.is_empty()).collect();
    let dir_season = dirs.last().and_then(|d| season_dir(d));
    let mut ep = (0..low.len()).find_map(|i| episode_at(&low, i).map(|e| (i, e)));
    if ep.is_none() {
        if let Some(s) = dir_season {
            ep = (0..low.len()).rev().find_map(|i| num(&low[i]).filter(|n| *n < 1000).map(|n| (i, (s, n))));
        }
    }
    let year_at = t.iter().enumerate().skip(1).rev().find_map(|(i, x)| num(x).filter(|y| (1900..2100).contains(y)).map(|y| (i, y)));
    let tags = ["480p", "720p", "1080p", "2160p", "4k", "bluray", "webrip", "web", "hdtv", "x264", "x265", "hevc", "hindi", "season"];
    let tag = low.iter().position(|x| tags.contains(&x.as_str()));
    let end = [ep.map(|e| e.0), year_at.map(|y| y.0), tag].into_iter().flatten().min().unwrap_or(t.len());
    let mut title = t[..end].join(" ");
    if ep.is_some() && (title.is_empty() || dir_season.is_some()) {
        if let Some(d) = dirs.iter().rev().find(|d| season_dir(d).is_none()) {
            let w = words(d);
            let cut = w.iter().position(|x| { let x = x.to_ascii_lowercase(); tags.contains(&x.as_str()) || season_dir(&x).is_some() }).unwrap_or(w.len());
            title = w[..cut].join(" ");
        }
    }
    let (season, episode) = ep.map_or((0, 0), |e| e.1);
    Parsed { title, year: year_at.map(|y| y.1), is_tv: ep.is_some(), season, episode }
}

fn get(url: &str, query: &[(&str, &str)]) -> Result<serde_json::Value, CoreError> {
    let mut req = ureq::get(url).timeout(std::time::Duration::from_secs(10));
    for (k, v) in query { req = req.query(k, v); }
    // Never pass ureq's error text on: it contains the URL with the API key.
    req.call().map_err(|e| CoreError::Tmdb(match e {
        ureq::Error::Status(code, _) => format!("TMDB returned HTTP {code}"),
        _ => "Could not reach TMDB".into(),
    }))?.into_json().map_err(|_| CoreError::Tmdb("Bad TMDB response".into()))
}

static CACHE: Mutex<Option<HashMap<String, Value>>> = Mutex::new(None);

#[uniffi::export]
pub fn scrape(api_key: String, file_name: String, folder: String) -> Result<Option<MediaInfo>, CoreError> {
    let p = parse_name(file_name, folder);
    if p.title.is_empty() { return Ok(None); }
    let kind = if p.is_tv { "tv" } else { "movie" };
    let id = format!("{kind}:{}", p.title.to_lowercase());
    let cached = CACHE.lock().unwrap().get_or_insert_with(HashMap::new).get(&id).cloned();
    let r = match cached {
        Some(v) => v,
        None => {
            let url = format!("https://api.themoviedb.org/3/search/{kind}");
            let mut q = vec![("api_key", api_key.as_str()), ("query", p.title.as_str())];
            let year = p.year.map(|y| y.to_string());
            if let (false, Some(y)) = (p.is_tv, year.as_deref()) { q.push(("year", y)); }
            let v = get(&url, &q)?["results"][0].clone();
            CACHE.lock().unwrap().get_or_insert_with(HashMap::new).insert(id, v.clone());
            v
        }
    };
    let Some(title) = r["title"].as_str().or(r["name"].as_str()) else { return Ok(None) };
    let mut episode_title = String::new();
    if let (true, Some(show)) = (p.is_tv, r["id"].as_u64()) {
        let url = format!("https://api.themoviedb.org/3/tv/{show}/season/{}/episode/{}", p.season, p.episode);
        if let Ok(e) = get(&url, &[("api_key", api_key.as_str())]) { episode_title = e["name"].as_str().unwrap_or("").into(); }
    }
    let img = |k: &str, size: &str| r[k].as_str().map(|x| format!("https://image.tmdb.org/t/p/{size}{x}"));
    Ok(Some(MediaInfo {
        title: title.into(),
        overview: r["overview"].as_str().unwrap_or("").into(),
        poster_url: img("poster_path", "w185"),
        backdrop_url: img("backdrop_path", "w780"),
        episode_title,
    }))
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn parses() {
        for (f, d) in [("Dark.S01E02.720p.mkv", ""), ("Dark 1x02.mkv", ""), ("Dark S01 E02.mkv", ""), ("02.mkv", "TV/Dark/Season 1")] {
            let p = parse_name(f.into(), d.into());
            assert_eq!((p.title.as_str(), p.season, p.episode), ("Dark", 1, 2), "{f}");
        }
        let m = parse_name("Blade.Runner.2049.2017.1080p.mkv".into(), "Movies".into());
        assert_eq!((m.title.as_str(), m.year, m.is_tv), ("Blade Runner 2049", Some(2017), false));
    }
}
