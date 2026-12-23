use ed25519_dalek::{
    SigningKey, VerifyingKey,
    pkcs8::{DecodePrivateKey, DecodePublicKey},
};
use std::{
    collections::{HashMap, HashSet},
    env, fs,
    path::PathBuf,
    sync::Arc,
};
use tokio::sync::Semaphore;

pub struct Peer {
    pub port: u16,
    pub keys: Vec<VerifyingKey>,
}

pub struct Service {
    pub signer: SigningKey,
    pub platform: VerifyingKey,
    pub peers: HashMap<&'static str, Peer>,
    pub dir: PathBuf,
    pub evidence: u16,
    pub slots: Arc<Semaphore>,
    pub claims: crate::admission::Claims,
}

impl Service {
    pub fn load() -> Result<Self, Box<dyn std::error::Error>> {
        let signer = SigningKey::from_pkcs8_der(&fs::read(env::var("AGENT_PRIVATE")?)?)?;
        let platform = VerifyingKey::from_public_key_der(&fs::read(env::var("PLATFORM_PUBLIC")?)?)?;
        let base: u16 = env::var("AGENT_BASE_PORT")?.parse()?;
        let evidence = env::var("EVIDENCE_PORT")?.parse()?;
        let compose = protocol::compose();
        if compose && (base != 19081 || evidence != 19100) {
            return Err("invalid container ports".into());
        }
        let pins = PathBuf::from(env::var("AGENT_PINS")?);
        let mut seen = HashSet::from([protocol::key_id(&platform)]);
        let mut peers = HashMap::new();
        let roles = protocol::transport::AGENTS
            .iter()
            .map(|&(name, port, _, offset)| (name, port, offset))
            .chain([
                ("Orchestrator", 19101, 8),
                ("Merchant", 19084, 4),
                ("Calendar", 19097, 16),
            ]);
        for (role, container_port, offset) in roles {
            if (matches!(role, "Merchant" | "PaymentAgent")
                || crate::meeting::ROLES.contains(&role))
                && !compose
                && !pins.join(role).try_exists()?
            {
                continue; // Check optional peers when accepting the corresponding mandate.
            }
            let mut keys = Vec::new();
            for entry in fs::read_dir(pins.join(role))? {
                let file = entry?;
                if !file.file_type()?.is_file() {
                    return Err("invalid pin".into());
                }
                let key = VerifyingKey::from_public_key_der(&fs::read(file.path())?)?;
                let id = protocol::key_id(&key);
                if file.file_name() != std::ffi::OsStr::new(&format!("{id}.pub"))
                    || !seen.insert(id)
                {
                    return Err("invalid or overlapping pin".into());
                }
                keys.push(key);
            }
            if keys.is_empty() {
                return Err("missing pin".into());
            }
            if role == "Orchestrator" {
                if !keys.contains(&signer.verifying_key()) {
                    return Err("incorrect signing identity".into());
                }
                continue;
            }
            let override_port = match role {
                "Merchant" => env::var_os("MERCHANT_PORT"),
                "PaymentAgent" => env::var_os("PAYMENT_AGENT_PORT"),
                _ => None,
            };
            let port = match override_port {
                Some(value) => value.to_str().ok_or("invalid port")?.parse()?,
                None if compose => container_port,
                None => base.checked_add(offset).ok_or("invalid base port")?,
            };
            if compose && port != container_port {
                return Err("invalid container peer port".into());
            }
            peers.insert(role, Peer { port, keys });
        }
        let dir = PathBuf::from(env::var("RUN_DIR")?);
        fs::create_dir_all(&dir)?;
        Ok(Self {
            signer,
            platform,
            peers,
            dir,
            evidence,
            slots: Arc::new(Semaphore::new(32)),
            claims: Default::default(),
        })
    }
}
