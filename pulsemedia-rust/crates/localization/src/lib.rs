use app_core::LanguageOption;
use serde::{Deserialize, Serialize};
use std::collections::HashMap;

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct LocalizedBundle {
    pub language: String,
    pub is_rtl: bool,
    pub strings: HashMap<String, String>,
}

pub struct Localizer {
    en: LocalizedBundle,
    ar: LocalizedBundle,
}

impl Localizer {
    pub fn load_embedded() -> Self {
        let en: LocalizedBundle =
            serde_json::from_str(include_str!("../locales/en.json")).expect("valid en.json");
        let ar: LocalizedBundle =
            serde_json::from_str(include_str!("../locales/ar.json")).expect("valid ar.json");
        Self { en, ar }
    }

    pub fn text<'a>(&'a self, lang: LanguageOption, key: &'a str) -> &'a str {
        let bundle = match lang {
            LanguageOption::English => &self.en,
            LanguageOption::Arabic => &self.ar,
        };
        bundle
            .strings
            .get(key)
            .or_else(|| self.en.strings.get(key))
            .map(String::as_str)
            .unwrap_or(key)
    }

    pub fn is_rtl(&self, lang: LanguageOption) -> bool {
        match lang {
            LanguageOption::English => self.en.is_rtl,
            LanguageOption::Arabic => self.ar.is_rtl,
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn en_and_ar_have_matching_keys() {
        let loc = Localizer::load_embedded();
        assert!(!loc.is_rtl(LanguageOption::English));
        assert!(loc.is_rtl(LanguageOption::Arabic));
        for key in loc.en.strings.keys() {
            assert!(
                loc.ar.strings.contains_key(key),
                "Missing Arabic translation for key: {key}"
            );
        }
    }
}
