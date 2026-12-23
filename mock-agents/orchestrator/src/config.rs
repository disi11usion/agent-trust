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
        let pins = PathBuf::from(env::var("AGENT_PINS")?);
        let mut seen = HashSet::from([protocol::key_id(&platform)]);
        let mut peers = HashMap::new();
        for (role, offset) in [
            ("SearchAgent-A", 0),
            ("SearchAgent-B", 1),
            ("SearchAgent-C", 2),
            ("ComparisonAgent", 5),
            ("PlannerAgent", 6),
            ("OrderAgent", 7),
            ("Orchestrator", 0),
            ("Merchant", 4),
            ("PaymentAgent", 12),
            ("CalendarAgent", 13),
            ("SchedulerAgent", 14),
            ("BookingAgent", 15),
            ("Calendar", 16),
        ] {
            if (matches!(role, "Merchant" | "PaymentAgent")
                || crate::meeting::ROLES.contains(&role))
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
                None => base.checked_add(offset).ok_or("invalid base port")?,
            };
            peers.insert(role, Peer { port, keys });
        }
        let dir = PathBuf::from(env::var("RUN_DIR")?);
        fs::create_dir_all(&dir)?;
        Ok(Self {
            signer,
            platform,
            peers,
            dir,
            evidence: env::var("EVIDENCE_PORT")?.parse()?,
            slots: Arc::new(Semaphore::new(32)),
            claims: Default::default(),
        })
    }
}
