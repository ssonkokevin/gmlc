#!/bin/bash
# GMLC 5G End-to-End Test Script for VM
# Run on: root@onboarding (10.44.44.121)
# Prerequisites: 5gcore stack running, GMLC deployed, esmlc-sim.py available

set -e

GMLC="http://localhost:8082"
AMF="http://localhost:8001"
LMF="http://localhost:8003"
ESMLC_PORT=9090

echo "=== GMLC 5G NAMF End-to-End Test ==="
echo ""

# 1. Health checks
echo "1. Health checks..."
echo "   GMLC:"; curl -s $GMLC/v1/health | python3 -m json.tool
echo "   AMF:"; curl -s $AMF/health | python3 -m json.tool
echo "   LMF:"; curl -s $LMF/health | python3 -m json.tool

# 2. Register a test client
echo ""
echo "2. Registering test client..."
CLIENT_RESP=$(curl -s -X POST $GMLC/v1/admin/clients \
  -H "X-Admin-Key: $GMLC_ADMIN_KEY" \
  -H "Content-Type: application/json" \
  -d '{"name":"test-5g","purposes":["FLEET_MANAGEMENT"],"ratePerSecond":10,"ratePerDay":1000}')
echo "   $CLIENT_RESP"
API_KEY=$(echo "$CLIENT_RESP" | python3 -c "import sys,json; print(json.load(sys.stdin)['apiKey'])")
echo "   API Key: $API_KEY"

# 3. Grant consent
echo ""
echo "3. Granting consent..."
curl -s -X POST $GMLC/v1/consents \
  -H "Authorization: Bearer $API_KEY" \
  -H "Content-Type: application/json" \
  -d '{"msisdn":"254700000001","purpose":"FLEET_MANAGEMENT","channel":"sms"}' | python3 -m json.tool

# 4. Test location request (NAMF path)
echo ""
echo "4. Testing 5G location request (NAMF)..."
curl -s -X POST $GMLC/v1/locations \
  -H "Authorization: Bearer $API_KEY" \
  -H "Content-Type: application/json" \
  -d '{"msisdn":"254700000001","purpose":"FLEET_MANAGEMENT","accuracyMeters":50,"priority":"NORMAL"}' | python3 -m json.tool

echo ""
echo "=== Test complete ==="
echo "Check AMF logs: docker logs custom-amf"
echo "Check LMF logs: docker logs custom-lmf"
echo "Check GMLC logs: docker logs gmlc"
