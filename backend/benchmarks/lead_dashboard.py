"""Measure the Lead dashboard through HTTP against the synthetic benchmark database."""

import argparse
from concurrent.futures import ThreadPoolExecutor
from getpass import getpass
from http.client import HTTPConnection
import json
from math import ceil
import os
from time import perf_counter
from urllib.parse import urlsplit


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--base-url", default="http://127.0.0.1:8081/crm-korean/api/v1")
    parser.add_argument("--requests", type=int, default=300)
    parser.add_argument("--warmup", type=int, default=50)
    parser.add_argument("--concurrency", type=int, default=1)
    args = parser.parse_args()
    if not 1 <= args.concurrency <= args.requests or args.warmup < 0:
        parser.error("Require 1 <= concurrency <= requests and warmup >= 0")

    url = urlsplit(args.base_url)
    if url.scheme != "http" or url.hostname not in {"127.0.0.1", "localhost"}:
        parser.error("Use an HTTP backend on localhost with a disposable benchmark account")
    root = url.path.rstrip("/")
    endpoint = root + "/dashboard/leads?from=2036-01-01&to=2036-01-25"

    def connect():
        return HTTPConnection(url.hostname, url.port or 80, timeout=15)

    login = connect()
    try:
        password = os.environ.get("CRM_BENCHMARK_PASSWORD") or getpass("Benchmark account password: ")
        login.request("POST", root + "/auth/token",
                      json.dumps({"username": os.environ.get("CRM_BENCHMARK_USERNAME", "admin"), "password": password}),
                      {"Content-Type": "application/json"})
        response = login.getresponse()
        body = response.read()
        if response.status != 200:
            raise RuntimeError(f"Login returned HTTP {response.status}")
        token = json.loads(body)["result"]["accessToken"]
    finally:
        login.close()

    def measure(warmup, measured):
        conn = connect()
        times = []
        try:
            for i in range(warmup + measured):
                start = perf_counter()
                conn.request("GET", endpoint, headers={"Authorization": "Bearer " + token})
                response = conn.getresponse()
                body = response.read()
                elapsed = (perf_counter() - start) * 1000
                if response.status != 200:
                    raise RuntimeError(f"Dashboard returned HTTP {response.status}")
                result = json.loads(body)["result"]
                if (result["totalLeads"], result["openLeads"], len(result["stages"])) != (100000, 60000, 5):
                    raise RuntimeError("Dashboard counts differ from the benchmark fixture")
                if i >= warmup:
                    times.append(elapsed)
        finally:
            conn.close()
        return times

    count, remainder = divmod(args.requests, args.concurrency)
    with ThreadPoolExecutor(max_workers=args.concurrency) as pool:
        futures = [pool.submit(measure, args.warmup, count + int(i < remainder))
                   for i in range(args.concurrency)]
        timings = sorted(value for future in futures for value in future.result())
    print(json.dumps({
        "dataset_leads": 100000,
        "requests": len(timings),
        "warmup_requests_per_worker": args.warmup,
        "concurrency": args.concurrency,
        "p50_ms": round(timings[ceil(0.50 * len(timings)) - 1], 2),
        "p95_ms": round(timings[ceil(0.95 * len(timings)) - 1], 2),
        "errors": 0,
    }))


if __name__ == "__main__":
    main()
