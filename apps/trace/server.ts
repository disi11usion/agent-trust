import { site } from "../shared/site";
import { base } from "../shared/config";
import { listen } from "../shared/listen";
import { traceApp } from "./app";
const config = base();
const app = traceApp(config);
site(app, "trace");
listen(app.fetch, config.port, process.env.APP_SOCKET);
