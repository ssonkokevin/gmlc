#!/usr/bin/env python3
"""Simulated E-SMLC / LMF Provider for GMLC 5G testing.

Returns a standards-shaped location result (TS 29.572 Nlmf_Location)
so the LMF can forward it to the AMF, which forwards to the GMLC.

Run: python3 esmlc-sim.py --port 9090 --lat -1.286389 --lon 36.817223 --uncertainty 50
"""

import argparse
import json
import http.server
import socketserver
from datetime import datetime, timezone
import uuid

class ESMLCProvider(http.server.BaseHTTPRequestHandler):
    def do_POST(self):
        content_len = int(self.headers.get('Content-Length', 0))
        body = json.loads(self.rfile.read(content_len)) if content_len else {}
        supi = body.get('supi', 'imsi-254700000001')
        lat = self.server.lat
        lon = self.server.lon
        unc = self.server.uncertainty
        method = self.server.method

        result = {
            "latitude": lat,
            "longitude": lon,
            "accuracy": unc,
            "age_seconds": 2,
            "timestamp": datetime.now(timezone.utc).isoformat(),
            "method": method,
            "provider": "esmlc-sim",
        }
        self.send_response(200)
        self.send_header('Content-Type', 'application/json')
        self.end_headers()
        self.wfile.write(json.dumps(result).encode())

    def log_message(self, format, *args):
        print(f"[ESMLC-SIM] {args[0]} {args[1]} {args[2]}")

def main():
    parser = argparse.ArgumentParser()
    parser.add_argument('--port', type=int, default=9090)
    parser.add_argument('--lat', type=float, default=-1.286389)
    parser.add_argument('--lon', type=float, default=36.817223)
    parser.add_argument('--uncertainty', type=int, default=50)
    parser.add_argument('--method', default='A-GNSS')
    args = parser.parse_args()

    class Handler(ESMLCProvider):
        pass

    with socketserver.TCPServer(("", args.port), Handler) as httpd:
        httpd.lat = args.lat
        httpd.lon = args.lon
        httpd.uncertainty = args.uncertainty
        httpd.method = args.method
        print(f"ESMLC-SIM listening on port {args.port}")
        print(f"  Location: {args.lat}, {args.lon} +/- {args.uncertainty}m ({args.method})")
        httpd.serve_forever()

if __name__ == '__main__':
    main()
