"""HTTP surface of the processor (docs/CONTRACTS.md "Processor endpoints")."""
import hmac
import logging
from contextlib import asynccontextmanager

from fastapi import FastAPI, Header, HTTPException
from fastapi.responses import JSONResponse

from . import keys, volume
from .config import Config
from .pipeline import Pipeline
from .runner import Runner
from .webapi import WebApi

log = logging.getLogger("attune_processor")


def register_key(api: WebApi, keypair: keys.KeyPair) -> None:
    try:
        r = api.post_key(keypair.public_b64, keypair.fingerprint)
    except Exception as e:
        log.error("could not register processor key: %s", e)
        return
    if r.status_code == 409:
        log.error("web app holds a different processor key (409); clips sealed to it cannot be opened here. "
                  "The owner must reset the key in the dashboard. Fingerprint here: %s", keypair.fingerprint)
    elif r.is_error:
        log.error("key registration failed: HTTP %d", r.status_code)


def create_app(cfg: Config | None = None, api: WebApi | None = None, autostart: bool = True) -> FastAPI:
    cfg = cfg or Config()
    state: dict = {}

    @asynccontextmanager
    async def lifespan(app: FastAPI):
        web = api or WebApi(cfg.web_base, cfg.processor_token)
        try:
            volume.unlock_if_configured()
            keypair = keys.load_or_create(cfg.key_path)
        except Exception as e:
            log.exception("boot failed")
            runner = Runner(web, None)  # type: ignore[arg-type]
            runner.fail(f"boot: {type(e).__name__}: {e}")
            state.update(runner=runner, keypair=None)
            yield
            return
        log.info("processor key fingerprint %s", keypair.fingerprint)
        runner = Runner(web, Pipeline(cfg, keypair))
        state.update(runner=runner, keypair=keypair)
        app.state.runner = runner
        register_key(web, keypair)
        if autostart:
            runner.start()
        yield

    app = FastAPI(title="Attune processor", lifespan=lifespan, docs_url=None, redoc_url=None, openapi_url=None)

    @app.get("/public-key")
    def public_key():
        kp = state.get("keypair")
        if kp is None:
            raise HTTPException(503, "key unavailable")
        return {"publicKey": kp.public_b64, "fingerprint": kp.fingerprint}

    @app.get("/status")
    def status():
        return state["runner"].status()

    @app.post("/run")
    def run(authorization: str = Header(default="")):
        expected = f"Bearer {cfg.processor_token}"
        if not cfg.processor_token or not hmac.compare_digest(authorization.encode(), expected.encode()):
            raise HTTPException(401, "unauthorized")
        runner: Runner = state["runner"]
        if state.get("keypair") is None:
            raise HTTPException(503, "processor failed to boot")
        started = runner.start()
        return JSONResponse(runner.status(), status_code=202 if started else 200)

    return app


def main() -> None:
    import uvicorn

    logging.basicConfig(level=logging.INFO, format="%(asctime)s %(levelname)s %(name)s: %(message)s")
    uvicorn.run(create_app(), host="0.0.0.0", port=8080, log_level="info", access_log=False)


if __name__ == "__main__":
    main()
