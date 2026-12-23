// Only the edge network or the host gateway socket may supply the client address.
use axum::{
    Router,
    extract::Request,
    http::{HeaderMap, StatusCode, uri::Authority},
    middleware::{self, Next},
};
use std::{
    collections::{HashMap, VecDeque},
    env, fs, io,
    net::IpAddr,
    os::unix::fs::{FileTypeExt, PermissionsExt},
    sync::{Arc, Mutex},
    time::{Duration, Instant},
};
use tokio::net::{TcpListener, UnixListener, UnixStream};

const SOCKET: &str = "/gateway/run.sock";
const WINDOW: Duration = Duration::from_secs(60);

#[derive(Default)]
struct Budget {
    clients: HashMap<IpAddr, u8>,
    arrivals: VecDeque<(Instant, IpAddr)>,
}

impl Budget {
    fn admit(&mut self, ip: IpAddr, now: Instant) -> Result<(), StatusCode> {
        while let Some(&(at, client)) = self.arrivals.front() {
            if now.duration_since(at) < WINDOW {
                break;
            }
            self.arrivals.pop_front();
            let count = self.clients.get_mut(&client).unwrap();
            *count -= 1;
            if *count == 0 {
                self.clients.remove(&client);
            }
        }
        // Bound both the address map and the rolling log (4096 * 60 arrivals).
        if self.clients.len() >= 4096 && !self.clients.contains_key(&ip) {
            return Err(StatusCode::TOO_MANY_REQUESTS);
        }
        let count = self.clients.entry(ip).or_default();
        if *count >= 60 {
            return Err(StatusCode::TOO_MANY_REQUESTS);
        }
        *count += 1;
        self.arrivals.push_back((now, ip));
        Ok(())
    }
}

struct Gate {
    origin: String,
    budget: Mutex<Budget>,
}

impl Gate {
    fn new(origin: &str) -> Result<Self, &'static str> {
        let authority = origin
            .strip_prefix("https://")
            .and_then(|s| s.parse::<Authority>().ok())
            .filter(|a| !a.host().is_empty() && !a.as_str().contains('@'));
        if authority.is_none() {
            return Err("expected a single HTTPS origin");
        }
        Ok(Self {
            origin: origin.into(),
            budget: Mutex::default(),
        })
    }

    fn check(&self, headers: &HeaderMap, now: Instant) -> Result<(), StatusCode> {
        let single = |name: &'static str| {
            let mut values = headers.get_all(name).iter();
            let value = values.next()?.to_str().ok()?;
            values.next().is_none().then_some(value)
        };
        if single("origin") != Some(&self.origin) {
            return Err(StatusCode::FORBIDDEN);
        }
        let ip = single("x-demo-client")
            .and_then(|s| s.parse::<IpAddr>().ok())
            .ok_or(StatusCode::FORBIDDEN)?;
        let mut content = single("content-type")
            .unwrap_or("")
            .split(';')
            .map(str::trim);
        if !content
            .next()
            .unwrap()
            .eq_ignore_ascii_case("application/json")
            || content
                .next()
                .is_some_and(|s| !s.eq_ignore_ascii_case("charset=utf-8"))
            || content.next().is_some()
        {
            return Err(StatusCode::UNSUPPORTED_MEDIA_TYPE);
        }
        self.budget
            .lock()
            .map_err(|_| StatusCode::SERVICE_UNAVAILABLE)?
            .admit(ip.to_canonical(), now)
    }
}

async fn socket() -> io::Result<UnixListener> {
    // Only replace a stale socket left by a previous process.
    if let Ok(meta) = fs::symlink_metadata(SOCKET)
        && meta.file_type().is_socket()
        && let Err(e) = UnixStream::connect(SOCKET).await
        && e.kind() == io::ErrorKind::ConnectionRefused
    {
        fs::remove_file(SOCKET)?;
    }
    let socket = UnixListener::bind(SOCKET)?;
    fs::set_permissions(SOCKET, fs::Permissions::from_mode(0o666))?;
    Ok(socket)
}

pub(super) async fn serve(
    runs: Router,
    health: Router,
    port: u16,
) -> Result<(), Box<dyn std::error::Error>> {
    if !protocol::compose() {
        axum::serve(
            TcpListener::bind(("127.0.0.1", port)).await?,
            runs.merge(health),
        )
        .await?;
        return Ok(());
    }
    if port != 19101 {
        return Err("invalid orchestrator port".into());
    }
    let gate = Arc::new(Gate::new(&env::var("DEMO_ORIGIN")?)?);
    let runs = runs.route_layer(middleware::from_fn(move |req: Request, next: Next| {
        let allowed = gate.check(req.headers(), Instant::now());
        async move {
            allowed?;
            Ok::<_, StatusCode>(next.run(req).await)
        }
    }));
    match env::var("RUN_SOCKET").as_deref() {
        Err(env::VarError::NotPresent) => {
            axum::serve(
                TcpListener::bind(("run-inlet", port)).await?,
                runs.merge(health),
            )
            .await?;
        }
        Ok(SOCKET) => {
            let local = TcpListener::bind(("127.0.0.1", port)).await?;
            tokio::select! {
                result = axum::serve(socket().await?, runs) => result?,
                result = axum::serve(local, health) => result?,
            }
        }
        _ => return Err("invalid run socket".into()),
    }
    Ok(())
}

#[test]
fn compose_requires_one_origin_json_and_a_rolling_client_budget() {
    for origin in [
        "http://localhost",
        "https://user@host",
        "https://localhost/path",
    ] {
        assert!(Gate::new(origin).is_err());
    }
    let gate = Gate::new("https://localhost:8443").unwrap();
    let mut h = HeaderMap::new();
    let now = Instant::now();
    h.insert("x-demo-client", "192.0.2.1".parse().unwrap());
    h.insert("origin", "https://localhost:8443.other".parse().unwrap());
    assert_eq!(gate.check(&h, now), Err(StatusCode::FORBIDDEN));
    h.insert("origin", "https://localhost:8443".parse().unwrap());
    assert_eq!(gate.check(&h, now), Err(StatusCode::UNSUPPORTED_MEDIA_TYPE));
    h.insert(
        "content-type",
        "application/json; charset=utf-8".parse().unwrap(),
    );
    for _ in 0..60 {
        gate.check(&h, now).unwrap();
    }
    assert_eq!(
        gate.check(&h, now + Duration::from_secs(59)),
        Err(StatusCode::TOO_MANY_REQUESTS)
    );
    h.insert("x-demo-client", "192.0.2.2".parse().unwrap());
    gate.check(&h, now + Duration::from_secs(59)).unwrap();
    h.insert("x-demo-client", "192.0.2.1".parse().unwrap());
    gate.check(&h, now + Duration::from_secs(60)).unwrap();
    h.append("origin", "https://localhost:8443".parse().unwrap());
    assert_eq!(gate.check(&h, now), Err(StatusCode::FORBIDDEN));
}
