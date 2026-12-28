use jni::objects::{JClass, JString};
use jni::sys::jstring;
use jni::JNIEnv;
use serde_json::{json, Map, Value};
use std::collections::BTreeMap;
use std::ffi::OsStr;
use std::fs;
use std::path::{Path, PathBuf};

const MAX_FILES: u64 = 250_000;
const MAX_ENTRIES: u64 = 500_000;
const MAX_DEPTH: usize = 40;

#[derive(Default, Clone)]
struct CategoryStats {
    files: u64,
    bytes: u64,
}

#[derive(Default)]
struct ScanState {
    file_count: u64,
    total_bytes: u64,
    skipped_entries: u64,
    visited_entries: u64,
    truncated: bool,
    categories: BTreeMap<String, CategoryStats>,
}

fn extension_category(extension: &str) -> &'static str {
    match extension.to_ascii_lowercase().as_str() {
        "png" | "jpg" | "jpeg" | "webp" | "bmp" | "tga" | "dds" | "ktx" | "ktx2" => "textures",
        "obj" | "glb" | "gltf" | "fbx" | "stl" => "models",
        "ogg" | "wav" | "mp3" | "flac" | "opus" => "audio",
        "glsl" | "vsh" | "fsh" | "vert" | "frag" | "shader" | "inc" => "shaders",
        "json" | "json5" | "xml" | "yaml" | "yml" | "lang" | "txt" | "csv" | "patch" => "data",
        "dll" | "exe" | "so" | "dylib" => "managed",
        "zip" | "gz" | "tgz" | "tar" | "7z" => "archives",
        _ => "other",
    }
}

fn visit(path: &Path, depth: usize, state: &mut ScanState) {
    if state.file_count >= MAX_FILES {
        state.truncated = true;
        return;
    }
    if depth > MAX_DEPTH {
        state.skipped_entries += 1;
        state.truncated = true;
        return;
    }

    let entries = match fs::read_dir(path) {
        Ok(entries) => entries,
        Err(_) => {
            state.skipped_entries += 1;
            return;
        }
    };

    for entry in entries {
        if state.file_count >= MAX_FILES || state.visited_entries >= MAX_ENTRIES {
            state.truncated = true;
            break;
        }
        state.visited_entries += 1;
        let entry = match entry {
            Ok(entry) => entry,
            Err(_) => {
                state.skipped_entries += 1;
                continue;
            }
        };
        let file_type = match entry.file_type() {
            Ok(kind) => kind,
            Err(_) => {
                state.skipped_entries += 1;
                continue;
            }
        };

        // Never follow symlinks: the selected game tree may contain mod-provided links.
        if file_type.is_symlink() {
            state.skipped_entries += 1;
            continue;
        }
        if file_type.is_dir() {
            visit(&entry.path(), depth + 1, state);
            continue;
        }
        if !file_type.is_file() {
            state.skipped_entries += 1;
            continue;
        }

        let metadata = match entry.metadata() {
            Ok(metadata) => metadata,
            Err(_) => {
                state.skipped_entries += 1;
                continue;
            }
        };
        let bytes = metadata.len();
        let entry_path = entry.path();
        let extension = entry_path
            .extension()
            .and_then(OsStr::to_str)
            .unwrap_or("");
        let category = extension_category(extension);

        state.file_count += 1;
        state.total_bytes = state.total_bytes.saturating_add(bytes);
        let bucket = state.categories.entry(category.to_string()).or_default();
        bucket.files += 1;
        bucket.bytes = bucket.bytes.saturating_add(bytes);
    }
}

fn recommendations(categories: &BTreeMap<String, CategoryStats>) -> Vec<String> {
    let mut result = Vec::new();
    let get = |key: &str| categories.get(key).map(|v| v.bytes).unwrap_or(0);

    if get("textures") >= 64 * 1024 * 1024 {
        result.push("Texturas: avaliar decodificação, redimensionamento e cache nativo; manter formatos e mipmaps compatíveis.".to_string());
    }
    if get("models") >= 32 * 1024 * 1024 {
        result.push("Modelos: avaliar indexação e preparação de malhas fora da thread principal.".to_string());
    }
    if get("data") >= 32 * 1024 * 1024 {
        result.push("Dados JSON/XML: avaliar parser e indexação incremental, comparando com o parser atual.".to_string());
    }
    if get("shaders") >= 16 * 1024 * 1024 {
        result.push("Shaders: avaliar cache de pré-processamento; a compilação GLSL continua sob responsabilidade do driver.".to_string());
    }
    if get("audio") >= 32 * 1024 * 1024 {
        result.push("Áudio: avaliar indexação e decodificação em segundo plano sem alterar o mixer do jogo.".to_string());
    }
    if get("managed") > 0 {
        result.push("Bibliotecas .NET detectadas: só podem ser substituídas por módulos Rust após reimplementar e integrar cada API.".to_string());
    }
    if result.is_empty() {
        result.push("Nenhuma categoria atingiu os limites iniciais; é necessário perfilar o jogo em execução antes de escolher um alvo.".to_string());
    }
    result
}

fn analyze_directory(root: &Path) -> Result<Value, String> {
    if !root.is_dir() {
        return Err("A pasta selecionada não existe ou não é um diretório".to_string());
    }
    let canonical: PathBuf = fs::canonicalize(root)
        .map_err(|error| format!("Não foi possível acessar a instalação: {error}"))?;
    let mut state = ScanState::default();
    visit(&canonical, 0, &mut state);

    let mut categories = Map::new();
    for (name, stats) in &state.categories {
        categories.insert(name.clone(), json!({
            "files": stats.files,
            "bytes": stats.bytes
        }));
    }

    Ok(json!({
        "schema": 1,
        "fileCount": state.file_count,
        "totalBytes": state.total_bytes,
        "skippedEntries": state.skipped_entries,
        "visitedEntries": state.visited_entries,
        "truncated": state.truncated,
        "categories": categories,
        "recommendations": recommendations(&state.categories)
    }))
}

fn analyze_json(root: &str) -> String {
    let value = match analyze_directory(Path::new(root)) {
        Ok(value) => value,
        Err(error) => json!({ "error": error }),
    };
    serde_json::to_string(&value).unwrap_or_else(|_| "{\"error\":\"Falha ao gerar relatório JSON\"}".to_string())
}

#[no_mangle]
pub extern "system" fn Java_git_artdeell_dnbootstrap_CarlRustAnalyzer_nativeAnalyze(
    mut env: JNIEnv,
    _class: JClass,
    game_directory: JString,
) -> jstring {
    let directory: String = match env.get_string(&game_directory) {
        Ok(value) => value.into(),
        Err(_) => return std::ptr::null_mut(),
    };

    let output = std::panic::catch_unwind(|| analyze_json(&directory))
        .unwrap_or_else(|_| "{\"error\":\"O analisador Rust encontrou uma falha interna\"}".to_string());

    match env.new_string(output) {
        Ok(value) => value.into_raw(),
        Err(_) => std::ptr::null_mut(),
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::time::{SystemTime, UNIX_EPOCH};

    #[test]
    fn classifies_asset_extensions_without_case_sensitivity() {
        assert_eq!(extension_category("PNG"), "textures");
        assert_eq!(extension_category("json"), "data");
        assert_eq!(extension_category("VSH"), "shaders");
        assert_eq!(extension_category("DLL"), "managed");
        assert_eq!(extension_category("unknown"), "other");
    }

    #[test]
    fn scans_files_and_counts_bytes_by_category() {
        let stamp = SystemTime::now()
            .duration_since(UNIX_EPOCH)
            .unwrap()
            .as_nanos();
        let root = std::env::temp_dir().join(format!("carlrust-test-{stamp}"));
        fs::create_dir_all(root.join("assets/textures")).unwrap();
        fs::create_dir_all(root.join("assets/shaders")).unwrap();
        fs::write(root.join("assets/textures/terrain.PNG"), vec![1u8; 128]).unwrap();
        fs::write(root.join("assets/shaders/chunk.vsh"), vec![2u8; 32]).unwrap();
        fs::write(root.join("manifest.json"), vec![3u8; 16]).unwrap();

        let report = analyze_directory(&root).unwrap();
        assert_eq!(report["fileCount"].as_u64(), Some(3));
        assert_eq!(report["totalBytes"].as_u64(), Some(176));
        assert_eq!(report["categories"]["textures"]["files"].as_u64(), Some(1));
        assert_eq!(report["categories"]["textures"]["bytes"].as_u64(), Some(128));
        assert_eq!(report["categories"]["shaders"]["bytes"].as_u64(), Some(32));
        assert_eq!(report["categories"]["data"]["bytes"].as_u64(), Some(16));

        fs::remove_dir_all(root).unwrap();
    }

    #[test]
    fn refuses_missing_or_invalid_directory() {
        let report = analyze_directory(Path::new("/carlrust/does-not-exist"));
        assert!(report.is_err());
    }

    #[test]
    fn recommends_large_texture_processing_as_a_candidate_not_a_conversion() {
        let mut categories = BTreeMap::new();
        categories.insert("textures".to_string(), CategoryStats {
            files: 20,
            bytes: 64 * 1024 * 1024,
        });
        let items = recommendations(&categories);
        assert!(items.iter().any(|item| item.contains("Texturas")));
        assert!(!items.iter().any(|item| item.contains("convertidos")));
    }
}
