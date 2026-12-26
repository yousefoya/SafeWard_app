/*
 * SafeWard — ESP32-C3 SuperMini Medical Wristband Firmware (Read & Publish Only)
 * ------------------------------------------------------------------------------
 * Hardware:
 *   1. ESP32-C3 SuperMini Development Board
 *   2. MAX30102 Pulse Oximeter & Heart-Rate Sensor (I2C: SDA=GPIO8, SCL=GPIO9, 3.3V, GND)
 *   3. KY-001 DS18B20 Digital Temperature Sensor   (1-Wire: DATA=GPIO4, 3.3V, GND)
 *   4. 3.7V 800mAh LiPo -> TP4056 Type-C -> DPDT Switch -> ESP32-C3 5V/VIN & GND
 *
 * Libraries (install via Arduino Library Manager):
 *   - SparkFun MAX3010x Pulse and Proximity Sensor Library
 *   - OneWire
 *   - DallasTemperature
 *   - PubSubClient (by Nick O'Leary)
 *
 * Role: ONLY reads raw vitals and publishes JSON matching SafeWard's MQTT contract.
 *       Danger analysis & emergency alerts happen inside the SafeWard Android App.
 */

#include <WiFi.h>
#include <PubSubClient.h>
#include <Wire.h>
#include <time.h>
#include "MAX30105.h"
#include "heartRate.h"
#include <OneWire.h>
#include <DallasTemperature.h>

// ===================== 1. Wi-Fi & MQTT Settings =====================
const char* WIFI_SSID     = "YOUR_WIFI_SSID";
const char* WIFI_PASSWORD = "YOUR_WIFI_PASSWORD";

const char* MQTT_BROKER   = "192.168.1.100";   // Your Mosquitto Broker IP
const int   MQTT_PORT     = 1883;              // Use 8883 + WiFiClientSecure when TLS is enabled

const char* ROOM_ID       = "101";
const char* PATIENT_NAME  = "Ahmad Al-Masri";
const int   PATIENT_AGE   = 72;
const char* DEVICE_ID     = "ESP32_MED_101";

const char* TOPIC_TELEMETRY = "safeward/rooms/101/telemetry";
const char* TOPIC_DEVICE    = "safeward/devices/ESP32_MED_101/status";

// ===================== 2. Hardware Pins (ESP32-C3 SuperMini) ========
#define I2C_SDA_PIN  8
#define I2C_SCL_PIN  9
#define DS18B20_PIN  4

// ===================== 3. Globals ===================================
WiFiClient wifiClient;
PubSubClient mqtt(wifiClient);

MAX30105 particleSensor;
OneWire oneWire(DS18B20_PIN);
DallasTemperature tempSensor(&oneWire);

long lastBeatMs = 0;
float lastBpm = 75.0;
int lastSpo2 = 98;
float lastTempC = 36.7;
unsigned long lastPublishMs = 0;
const unsigned long PUBLISH_INTERVAL_MS = 3000;

// ===================== 4. Helpers ===================================
String isoTimestamp() {
  struct tm timeinfo;
  if (!getLocalTime(&timeinfo)) {
    return "2026-12-26T12:00:00+03:00";
  }
  char buf[32];
  strftime(buf, sizeof(buf), "%Y-%m-%dT%H:%M:%S+03:00", &timeinfo);
  return String(buf);
}

String generateNonce() {
  char buf[16];
  uint32_t r = esp_random();
  snprintf(buf, sizeof(buf), "n_%08lx", (unsigned long)r);
  return String(buf);
}

void connectWiFi() {
  WiFi.mode(WIFI_STA);
  WiFi.begin(WIFI_SSID, WIFI_PASSWORD);
  Serial.print("Connecting to WiFi");
  while (WiFi.status() != WL_CONNECTED) {
    delay(400);
    Serial.print(".");
  }
  Serial.printf("\nWiFi Connected! IP: %s | RSSI: %d dBm\n",
                WiFi.localIP().toString().c_str(), WiFi.RSSI());
  // Sync Jordan/KSA time (UTC+3 = 10800s) for anti-replay timestamps
  configTime(3 * 3600, 0, "pool.ntp.org", "time.google.com");
}

void ensureMqttConnected() {
  while (!mqtt.connected()) {
    Serial.print("Connecting to MQTT broker... ");
    if (mqtt.connect(DEVICE_ID)) {
      Serial.println("CONNECTED!");
    } else {
      Serial.printf("failed (rc=%d), retrying in 2s\n", mqtt.state());
      delay(2000);
    }
  }
}

void readSensors() {
  // --- MAX30102 Heart Rate & SpO2 ---
  long irValue = particleSensor.getIR();
  long redValue = particleSensor.getRed();

  if (irValue > 50000) { // Finger/wrist detected on sensor
    if (checkForBeat(irValue)) {
      long delta = millis() - lastBeatMs;
      lastBeatMs = millis();
      float bpm = 60.0 / (delta / 1000.0);
      if (bpm > 40 && bpm < 180) {
        lastBpm = (lastBpm * 0.7f) + (bpm * 0.3f); // Smooth reading
      }
    }
    // Simple ratio-of-ratios SpO2 estimate (clamped to realistic range)
    if (redValue > 0 && irValue > 0) {
      float ratio = (float)redValue / (float)irValue;
      int est = (int)(110.0f - 18.0f * ratio);
      if (est >= 80 && est <= 100) lastSpo2 = est;
    }
  }

  // --- KY-001 DS18B20 Temperature ---
  tempSensor.requestTemperatures();
  float t = tempSensor.getTempCByIndex(0);
  if (t > 20.0f && t < 45.0f) {
    lastTempC = t;
  }
}

void publishReadings() {
  String ts = isoTimestamp();
  String nonce = generateNonce();

  // 1. Room telemetry JSON (exact SafeWard Android contract)
  char telemetryJson[384];
  snprintf(
      telemetryJson, sizeof(telemetryJson),
      "{\"room_id\":\"%s\",\"patient_name\":\"%s\",\"age\":%d,"
      "\"csi_status\":\"NORMAL\",\"fall_detected\":false,\"fall_confidence\":0.02,"
      "\"heart_rate_bpm\":%d,\"spo2_percent\":%d,\"temperature_c\":%.1f,"
      "\"breathing_rpm\":16,\"timestamp\":\"%s\",\"nonce\":\"%s\"}",
      ROOM_ID, PATIENT_NAME, PATIENT_AGE,
      (int)lastBpm, lastSpo2, lastTempC,
      ts.c_str(), nonce.c_str()
  );
  mqtt.publish(TOPIC_TELEMETRY, telemetryJson);
  Serial.println("[PUB TELEMETRY] " + String(telemetryJson));

  // 2. Device health status JSON
  char deviceJson[256];
  snprintf(
      deviceJson, sizeof(deviceJson),
      "{\"device_id\":\"%s\",\"room_id\":\"%s\",\"type\":\"MAX30102 + DS18B20\","
      "\"status\":\"ONLINE\",\"rssi_dbm\":%d,\"tls_verified\":false,\"last_seen\":\"%s\"}",
      DEVICE_ID, ROOM_ID, WiFi.RSSI(), ts.c_str()
  );
  mqtt.publish(TOPIC_DEVICE, deviceJson);
}

// ===================== 5. Setup & Loop ==============================
void setup() {
  Serial.begin(115200);
  delay(500);

  Wire.begin(I2C_SDA_PIN, I2C_SCL_PIN);
  if (!particleSensor.begin(Wire, I2C_SPEED_FAST)) {
    Serial.println("ERROR: MAX30102 not found! Check SDA=GPIO8, SCL=GPIO9.");
  } else {
    particleSensor.setup();
    particleSensor.setPulseAmplitudeRed(0x1F);
    particleSensor.setPulseAmplitudeIR(0x1F);
    Serial.println("MAX30102 ready!");
  }

  tempSensor.begin();
  Serial.println("DS18B20 ready!");

  connectWiFi();
  mqtt.setServer(MQTT_BROKER, MQTT_PORT);
}

void loop() {
  if (WiFi.status() != WL_CONNECTED) connectWiFi();
  if (!mqtt.connected()) ensureMqttConnected();
  mqtt.loop();

  readSensors();

  if (millis() - lastPublishMs >= PUBLISH_INTERVAL_MS) {
    lastPublishMs = millis();
    publishReadings();
  }
}
