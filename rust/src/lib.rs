uniffi::setup_scaffolding!();

#[derive(uniffi::Record, Debug, PartialEq)]
pub struct Parsed { pub title: String, pub year: Option<u32>, pub is_tv: bool }

#[derive(uniffi::Record)]
pub struct MediaInfo { pub title: String, pub overview: String, pub poster_url: Option<String> }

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

fn is_episode(t: &str) -> bool {
    let t = t.to_ascii_lowercase();
    t.strip_prefix('s').and_then(|r| r.split_once('e')).map_or(false, |(s, e)| {
        !s.is_empty() && !e.is_empty() && s.chars().chain(e.chars()).all(|c| c.is_ascii_digit())
    })
}

#[uniffi::export]
pub fn parse_name(file_name: String) -> Parsed {
    let stem = file_name.rsplit_once('.').map_or(file_name.as_str(), |x| x.0);
    let tokens: Vec<&str> = stem.split(|c: char| " ._-()[]".contains(c)).filter(|t| !t.is_empty()).collect();
    let tags = ["480p", "720p", "1080p", "2160p", "4k", "bluray", "webrip", "web", "hdtv", "x264", "x265"];
    let episode = tokens.iter().position(|t| is_episode(t));
    let year_at = tokens.iter().enumerate().skip(1).rev().find_map(|(i, t)| {
        t.parse::<u32>().ok().filter(|y| (1900..2100).contains(y)).map(|y| (i, y))
    });
    let tag = tokens.iter().position(|t| tags.contains(&t.to_ascii_lowercase().as_str()));
    let end = [episode, year_at.map(|y| y.0), tag].into_iter().flatten().min().unwrap_or(tokens.len());
    Parsed { title: tokens[..end].join(" "), year: year_at.map(|y| y.1), is_tv: episode.is_some() }
}

#[uniffi::export]
pub fn scrape(api_key: String, file_name: String) -> Result<Option<MediaInfo>, CoreError> {
    let p = parse_name(file_name);
    if p.title.is_empty() { return Ok(None); }
    let (kind, year_key) = if p.is_tv { ("tv", "first_air_date_year") } else { ("movie", "year") };
    let mut req = ureq::get(&format!("https://api.themoviedb.org/3/search/{kind}"))
        .timeout(std::time::Duration::from_secs(10))
        .query("api_key", &api_key)
        .query("query", &p.title);
    if let Some(y) = p.year { req = req.query(year_key, &y.to_string()); }
    // Never pass ureq's error text on: it contains the URL with the API key.
    let json: serde_json::Value = req.call().map_err(|e| CoreError::Tmdb(match e {
        ureq::Error::Status(code, _) => format!("TMDB returned HTTP {code}"),
        _ => "Could not reach TMDB".into(),
    }))?.into_json().map_err(|_| CoreError::Tmdb("Bad TMDB response".into()))?;
    let r = &json["results"][0];
    let title = r["title"].as_str().or(r["name"].as_str());
    Ok(title.map(|t| MediaInfo {
        title: t.into(),
        overview: r["overview"].as_str().unwrap_or("").into(),
        poster_url: r["poster_path"].as_str().map(|p| format!("https://image.tmdb.org/t/p/w342{p}")),
    }))
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn parses() {
        let m = parse_name("Blade.Runner.2049.2017.1080p.mkv".into());
        assert_eq!((m.title.as_str(), m.year, m.is_tv), ("Blade Runner 2049", Some(2017), false));
        let t = parse_name("Dark.S01E02.720p.mkv".into());
        assert_eq!((t.title.as_str(), t.is_tv), ("Dark", true));
    }
}
