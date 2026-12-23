/***************************************************************************//**
 * @file
 * @brief Minimal BLE control firmware for SOLUM BG22.
 ******************************************************************************/
#include <stdbool.h>
#include <stdio.h>
#include <string.h>

#include "em_cmu.h"
#include "em_gpio.h"
#include "sl_bt_api.h"
#include "sl_power_manager.h"
#include "sl_sleeptimer.h"
#include "app_assert.h"
#include "app.h"
#include "gatt_db.h"
#include "app_protocol.h"
#include "battery_diag.h"
#include "solum_display.h"

#define INVALID_HANDLE 0xff
#define INVALID_CONNECTION 0xff
#define APP_LED_LATCH_TICKS 4u
#define APP_LED_LATCH_STEP_MS 300u
#define APP_CONNECTION_GUARD_MS 15000u
#define APP_ADVERTISING_INTERVAL_MIN 1600u
#define APP_ADVERTISING_INTERVAL_MAX 2400u
#define APP_BOOT_ADVERTISING_WINDOW_MS 300000u
#define APP_POST_DISCONNECT_ADVERTISING_WINDOW_MS 60000u
#define APP_PERIODIC_ADVERTISING_WINDOW_MS 30000u
#define APP_ADVERTISING_SLEEP_INTERVAL_MS 600000u
#define APP_NFC_POLL_INTERVAL_MS 250u
#define APP_NFC_ADVERTISING_WINDOW_MS 60000u
#define ADV_FLAGS_GENERAL_DISCOVERABLE 0x06
#define AD_TYPE_FLAGS 0x01
#define AD_TYPE_COMPLETE_LOCAL_NAME 0x09
#define AD_TYPE_COMPLETE_128BIT_UUIDS 0x07
#define LED_BLUE_PORT gpioPortC
#define LED_BLUE_PIN 5u
#define LED_RED_PORT gpioPortC
#define LED_RED_PIN 6u
#define LED_GREEN_PORT gpioPortC
#define LED_GREEN_PIN 7u
#define NFC_POWER_DETECT_PORT gpioPortD
#define NFC_POWER_DETECT_PIN 0u
#define NFC_FIELD_DETECT_PORT gpioPortD
#define NFC_FIELD_DETECT_PIN 2u
#define NFC_SDA_DETECT_PORT gpioPortD
#define NFC_SDA_DETECT_PIN 3u

static uint8_t advertising_set_handle = INVALID_HANDLE;
static uint8_t active_connection = INVALID_CONNECTION;
static char g_device_name[18] = "SOLUM-BIG";
static app_state_t g_app_state;
static bool g_reboot_pending = false;
static bool g_display_refresh_pending = false;
static bool g_display_refresh_in_progress = false;
static bool g_advertising_active = false;
static bool g_bitmap_transfer_active = false;
static bool g_ble_window_timer_running = false;
static volatile bool g_ble_window_timer_fired = false;
static volatile bool g_nfc_poll_timer_fired = false;
static bool g_nfc_field_seen = false;
static uint64_t g_led_latch_deadline = 0u;
static uint64_t g_connection_guard_deadline = 0u;
static sl_sleeptimer_timer_handle_t g_ble_window_timer;
static sl_sleeptimer_timer_handle_t g_nfc_poll_timer;
static uint16_t g_debug_last_close_reason = 0u;
static bd_addr g_debug_last_peer_address;
static uint8_t g_debug_last_peer_address_type = 0u;
static uint8_t g_debug_last_peer_role = 0u;
static uint8_t g_debug_last_peer_bonding = 0u;
static uint8_t g_debug_last_peer_advertiser = INVALID_HANDLE;
static bool g_protocol_activity_seen = false;
static uint32_t g_debug_enabled_caps = 0u;
static const uint8_t g_service_uuid_le[16] = {
  0x01, 0x40, 0x3B, 0x2F, 0x2F, 0x0D, 0x6F, 0x9B,
  0x1A, 0x4F, 0x6A, 0x6D, 0x6C, 0x4F, 0xD1, 0xB2
};

typedef enum {
  APP_LED_MODE_IDLE = 0,
  APP_LED_MODE_RECEIVING,
  APP_LED_MODE_SUCCESS,
  APP_LED_MODE_ERROR,
} app_led_mode_t;

static app_led_mode_t g_led_mode = APP_LED_MODE_IDLE;

static void write_led(GPIO_Port_TypeDef port, unsigned int pin, bool value)
{
  if (value) {
    GPIO_PinOutClear(port, pin);
  } else {
    GPIO_PinOutSet(port, pin);
  }
}

static void set_leds(bool blue, bool red, bool green)
{
  write_led(LED_BLUE_PORT, LED_BLUE_PIN, blue);
  write_led(LED_RED_PORT, LED_RED_PIN, red);
  write_led(LED_GREEN_PORT, LED_GREEN_PIN, green);
}

static void leds_init(void)
{
  CMU_ClockEnable(cmuClock_GPIO, true);
  GPIO_PinModeSet(LED_BLUE_PORT, LED_BLUE_PIN, gpioModePushPull, 1);
  GPIO_PinModeSet(LED_RED_PORT, LED_RED_PIN, gpioModePushPull, 1);
  GPIO_PinModeSet(LED_GREEN_PORT, LED_GREEN_PIN, gpioModePushPull, 1);
  set_leds(false, false, false);
}

static void nfc_field_detect_init(void)
{
  CMU_ClockEnable(cmuClock_GPIO, true);
  GPIO_PinModeSet(NFC_POWER_DETECT_PORT, NFC_POWER_DETECT_PIN, gpioModeInputPullFilter, 0);
  GPIO_PinModeSet(NFC_FIELD_DETECT_PORT, NFC_FIELD_DETECT_PIN, gpioModeInputPullFilter, 0);
  GPIO_PinModeSet(NFC_SDA_DETECT_PORT, NFC_SDA_DETECT_PIN, gpioModeInputPullFilter, 0);
}

static bool nfc_field_detect_active(void)
{
  return (GPIO_PinInGet(NFC_POWER_DETECT_PORT, NFC_POWER_DETECT_PIN) != 0)
         || (GPIO_PinInGet(NFC_FIELD_DETECT_PORT, NFC_FIELD_DETECT_PIN) != 0)
         || (GPIO_PinInGet(NFC_SDA_DETECT_PORT, NFC_SDA_DETECT_PIN) != 0);
}

static void apply_led_mode(void)
{
  switch (g_led_mode) {
    case APP_LED_MODE_RECEIVING:
      set_leds(false, true, false);
      break;
    case APP_LED_MODE_SUCCESS:
      set_leds(false, false, true);
      break;
    case APP_LED_MODE_ERROR:
      set_leds(false, true, false);
      break;
    case APP_LED_MODE_IDLE:
    default:
      set_leds(false, false, false);
      break;
  }
}

static void set_led_mode(app_led_mode_t mode, uint8_t hold_ticks)
{
  g_led_mode = mode;
  if ((mode == APP_LED_MODE_IDLE) || (hold_ticks == 0u)) {
    g_led_latch_deadline = 0u;
  } else {
    uint32_t hold_ms = (uint32_t)hold_ticks * APP_LED_LATCH_STEP_MS;
    g_led_latch_deadline = sl_sleeptimer_get_tick_count64()
                           + sl_sleeptimer_ms_to_tick((uint16_t)hold_ms);
  }
  apply_led_mode();
}

static void reset_bitmap_transfer_state(void)
{
  solum_display_bitmap_clear();
  g_bitmap_transfer_active = false;
}

static void note_bitmap_transfer_activity(void)
{
  g_bitmap_transfer_active = true;
  set_led_mode(APP_LED_MODE_RECEIVING, 0u);
}

static void arm_connection_guard(void)
{
  g_protocol_activity_seen = false;
  g_connection_guard_deadline = sl_sleeptimer_get_tick_count64()
                                + sl_sleeptimer_ms_to_tick(APP_CONNECTION_GUARD_MS);
}

static void clear_connection_guard(void)
{
  g_protocol_activity_seen = false;
  g_connection_guard_deadline = 0u;
}

static void configure_known_cache_bypass_address(void)
{
  sl_status_t sc;
  bd_addr identity_address;
  bd_addr applied_address;
  uint8_t address_type;

  sc = sl_bt_system_get_identity_address(&identity_address, &address_type);
  if (sc != SL_STATUS_OK) {
    return;
  }

  if ((identity_address.addr[0] == 0x6Eu)
      && (identity_address.addr[1] == 0x55u)
      && (identity_address.addr[2] == 0x10u)
      && (identity_address.addr[3] == 0x52u)
      && (identity_address.addr[4] == 0xFDu)
      && (identity_address.addr[5] == 0x08u)) {
    const bd_addr patched_address = { .addr = { 0x6Eu, 0x55u, 0x10u, 0x52u, 0xFDu, 0xD8u } };
    sc = sl_bt_advertiser_set_random_address(advertising_set_handle,
                                             sl_bt_gap_static_address,
                                             patched_address,
                                             &applied_address);
    app_assert_status(sc);
  } else if ((identity_address.addr[0] == 0xD5u)
      && (identity_address.addr[1] == 0x48u)
      && (identity_address.addr[2] == 0x10u)
      && (identity_address.addr[3] == 0x52u)
      && (identity_address.addr[4] == 0xFDu)
      && (identity_address.addr[5] == 0x08u)) {
    const bd_addr patched_address = { .addr = { 0xD5u, 0x48u, 0x10u, 0x52u, 0xFDu, 0xD8u } };
    sc = sl_bt_advertiser_set_random_address(advertising_set_handle,
                                             sl_bt_gap_static_address,
                                             patched_address,
                                             &applied_address);
    app_assert_status(sc);
  } else if ((identity_address.addr[0] == 0xEAu)
      && (identity_address.addr[1] == 0x87u)
      && (identity_address.addr[2] == 0x71u)
      && (identity_address.addr[3] == 0x52u)
      && (identity_address.addr[4] == 0xFDu)
      && (identity_address.addr[5] == 0x08u)) {
    const bd_addr patched_address = { .addr = { 0xEAu, 0x87u, 0x71u, 0x52u, 0xFDu, 0xD8u } };
    sc = sl_bt_advertiser_set_random_address(advertising_set_handle,
                                             sl_bt_gap_static_address,
                                             patched_address,
                                             &applied_address);
    app_assert_status(sc);
  }
}

static void update_display_state_char(void)
{
  sl_status_t sc;
  uint8_t display_state = g_app_state.info.display_state;

  sc = sl_bt_gatt_server_write_attribute_value(gattdb_display_state,
                                               0,
                                               sizeof(display_state),
                                               &display_state);
  app_assert_status(sc);
}

static void write_identity_attributes(void)
{
  sl_status_t sc;
  bd_addr identity_address;
  uint8_t address_type;
  uint8_t system_id[8];
  size_t name_len;
  static const uint8_t fw_revision[] = "0.3.9n";

  sc = sl_bt_system_get_identity_address(&identity_address, &address_type);
  app_assert_status(sc);
  (void)address_type;

  (void)snprintf(g_device_name,
                 sizeof(g_device_name),
                 "SOLUM-B%02X%02X",
                 identity_address.addr[1],
                 identity_address.addr[0]);

  system_id[0] = identity_address.addr[5];
  system_id[1] = identity_address.addr[4];
  system_id[2] = identity_address.addr[3];
  system_id[3] = 0xFFu;
  system_id[4] = 0xFEu;
  system_id[5] = identity_address.addr[2];
  system_id[6] = identity_address.addr[1];
  system_id[7] = identity_address.addr[0];

  name_len = strlen(g_device_name);
  sc = sl_bt_gatt_server_write_attribute_value(gattdb_device_name,
                                               0,
                                               (uint16_t)name_len,
                                               (const uint8_t *)g_device_name);
  app_assert_status(sc);

  sc = sl_bt_gatt_server_write_attribute_value(gattdb_system_id,
                                               0,
                                               sizeof(system_id),
                                               system_id);
  app_assert_status(sc);

  sc = sl_bt_gatt_server_write_attribute_value(gattdb_firmware_revision_string,
                                               0,
                                               sizeof(fw_revision) - 1u,
                                               fw_revision);
  app_assert_status(sc);

  update_display_state_char();
}

static void configure_advertising_payload(void)
{
  sl_status_t sc;
  uint8_t adv_data[3 + 1 + 1 + sizeof(g_device_name)] = {
    2, AD_TYPE_FLAGS, ADV_FLAGS_GENERAL_DISCOVERABLE,
  };
  uint8_t scan_response[1 + 1 + sizeof(g_service_uuid_le)] = {
    17, AD_TYPE_COMPLETE_128BIT_UUIDS,
  };
  size_t name_len = strlen(g_device_name);

  adv_data[3] = (uint8_t)(name_len + 1u);
  adv_data[4] = AD_TYPE_COMPLETE_LOCAL_NAME;
  memcpy(&adv_data[5], g_device_name, name_len);

  memcpy(&scan_response[2], g_service_uuid_le, sizeof(g_service_uuid_le));

  sc = sl_bt_legacy_advertiser_set_data(advertising_set_handle,
                                        sl_bt_advertiser_advertising_data_packet,
                                        (uint8_t)(name_len + 5u),
                                        adv_data);
  app_assert_status(sc);

  sc = sl_bt_legacy_advertiser_set_data(advertising_set_handle,
                                        sl_bt_advertiser_scan_response_packet,
                                        sizeof(scan_response),
                                        scan_response);
  app_assert_status(sc);
}

static void ble_window_timer_callback(sl_sleeptimer_timer_handle_t *handle, void *data)
{
  (void)handle;
  (void)data;
  g_ble_window_timer_fired = true;
}

static void nfc_poll_timer_callback(sl_sleeptimer_timer_handle_t *handle, void *data)
{
  (void)handle;
  (void)data;
  g_nfc_poll_timer_fired = true;
}

static void schedule_ble_window_timer(uint32_t timeout_ms)
{
  sl_status_t sc;

  if (g_ble_window_timer_running) {
    (void)sl_sleeptimer_stop_timer(&g_ble_window_timer);
    g_ble_window_timer_running = false;
  }

  g_ble_window_timer_fired = false;
  sc = sl_sleeptimer_start_timer_ms(&g_ble_window_timer,
                                    timeout_ms,
                                    ble_window_timer_callback,
                                    NULL,
                                    0u,
                                    SL_SLEEPTIMER_NO_HIGH_PRECISION_HF_CLOCKS_REQUIRED_FLAG);
  if (sc == SL_STATUS_OK) {
    g_ble_window_timer_running = true;
  } else {
    set_led_mode(APP_LED_MODE_ERROR, APP_LED_LATCH_TICKS);
  }
}

static void schedule_nfc_poll_timer(void)
{
  (void)sl_sleeptimer_start_timer_ms(&g_nfc_poll_timer,
                                     APP_NFC_POLL_INTERVAL_MS,
                                     nfc_poll_timer_callback,
                                     NULL,
                                     0u,
                                     SL_SLEEPTIMER_NO_HIGH_PRECISION_HF_CLOCKS_REQUIRED_FLAG);
}

static void stop_advertising(void)
{
  if ((advertising_set_handle != INVALID_HANDLE) && g_advertising_active) {
    (void)sl_bt_advertiser_stop(advertising_set_handle);
  }
  g_advertising_active = false;
}

static void start_advertising(void)
{
  sl_status_t sc;

  if (g_advertising_active) {
    return;
  }

  configure_advertising_payload();

  sc = sl_bt_legacy_advertiser_start(advertising_set_handle,
                                     sl_bt_legacy_advertiser_connectable);
  if (sc != SL_STATUS_OK) {
    g_advertising_active = false;
    set_led_mode(APP_LED_MODE_ERROR, APP_LED_LATCH_TICKS);
    return;
  }
  g_advertising_active = true;
}

static void open_ble_window(uint32_t window_ms)
{
  start_advertising();
  schedule_ble_window_timer(window_ms);
}

static void close_ble_window_until_next_period(void)
{
  stop_advertising();
  schedule_ble_window_timer(APP_ADVERTISING_SLEEP_INTERVAL_MS);
}

static void send_protocol_response(uint8_t connection, const app_response_t *response)
{
  sl_status_t sc;

  sc = sl_bt_gatt_server_send_notification(connection,
                                           gattdb_response_tx,
                                           response->len,
                                           response->buffer);
  app_assert_status(sc);
}

static void handle_command_write(const sl_bt_evt_gatt_server_user_write_request_t *write_req)
{
  sl_status_t sc;
  app_request_t request;
  app_response_t response;
  bool should_refresh_display = false;
  bool is_bitmap_command = false;

  sc = sl_bt_gatt_server_send_user_write_response(write_req->connection,
                                                  write_req->characteristic,
                                                  0);
  app_assert_status(sc);

  g_protocol_activity_seen = true;
  g_connection_guard_deadline = 0u;

  if (!app_parse_request(write_req->value.data, write_req->value.len, &request)) {
    app_request_t invalid_request = { 0 };
    invalid_request.cmd_id = APP_CMD_PING;
    invalid_request.seq = (write_req->value.len >= 2u) ? write_req->value.data[1] : 0u;
    response.buffer[0] = invalid_request.cmd_id;
    response.buffer[1] = invalid_request.seq;
    response.buffer[2] = (uint8_t)APP_STATUS_INVALID_LENGTH;
    response.buffer[3] = 0u;
    response.buffer[4] = 0u;
    response.len = 5u;
    send_protocol_response(write_req->connection, &response);
    return;
  }

  if (request.cmd_id == APP_CMD_GET_INFO) {
    g_app_state.info.battery_mv = battery_diag_read_mv();
  }

  app_handle_request(&g_app_state, &request, &response);
  is_bitmap_command = (request.cmd_id == APP_CMD_BITMAP_BEGIN)
                      || (request.cmd_id == APP_CMD_BITMAP_CHUNK)
                      || (request.cmd_id == APP_CMD_BITMAP_COMMIT)
                      || (request.cmd_id == APP_CMD_BITMAP_CLEAR);
  if (response.buffer[2] == APP_STATUS_OK) {
    if ((request.cmd_id == APP_CMD_SET_TEST_MODE) || (request.cmd_id == APP_CMD_SET_TEXT) || (request.cmd_id == APP_CMD_SET_STATUS_CARD) || (request.cmd_id == APP_CMD_BITMAP_COMMIT) || (request.cmd_id == APP_CMD_BITMAP_CLEAR)) {
      should_refresh_display = true;
    }

    if ((request.cmd_id == APP_CMD_BITMAP_BEGIN) || (request.cmd_id == APP_CMD_BITMAP_CHUNK)) {
      note_bitmap_transfer_activity();
    } else if (request.cmd_id == APP_CMD_BITMAP_COMMIT) {
      g_bitmap_transfer_active = false;
      set_led_mode(APP_LED_MODE_SUCCESS, 0u);
    } else if (request.cmd_id == APP_CMD_BITMAP_CLEAR) {
      reset_bitmap_transfer_state();
      set_led_mode(APP_LED_MODE_IDLE, 0u);
    }
  } else if (is_bitmap_command) {
    reset_bitmap_transfer_state();
    set_led_mode(APP_LED_MODE_ERROR, APP_LED_LATCH_TICKS);
  }

  update_display_state_char();
  send_protocol_response(write_req->connection, &response);

  if (should_refresh_display) {
    g_display_refresh_pending = true;
  }

  if ((response.buffer[2] == APP_STATUS_OK) && (request.cmd_id == APP_CMD_REBOOT)) {
    g_reboot_pending = true;
  }
}

void app_init(void)
{
  leds_init();
  nfc_field_detect_init();
  app_state_init(&g_app_state);
  schedule_nfc_poll_timer();
  set_led_mode(APP_LED_MODE_IDLE, 0u);
}

void app_process_action(void)
{
  if (g_nfc_poll_timer_fired) {
    bool nfc_field_active;

    g_nfc_poll_timer_fired = false;
    nfc_field_active = nfc_field_detect_active();
    if (nfc_field_active && !g_nfc_field_seen) {
      g_nfc_field_seen = true;
      open_ble_window(APP_NFC_ADVERTISING_WINDOW_MS);
      set_led_mode(APP_LED_MODE_SUCCESS, APP_LED_LATCH_TICKS);
    } else if (!nfc_field_active) {
      g_nfc_field_seen = false;
    }
    schedule_nfc_poll_timer();
  }

  if (g_ble_window_timer_fired) {
    g_ble_window_timer_fired = false;
    g_ble_window_timer_running = false;
    if (active_connection != INVALID_CONNECTION) {
      schedule_ble_window_timer(APP_POST_DISCONNECT_ADVERTISING_WINDOW_MS);
    } else if (g_advertising_active) {
      close_ble_window_until_next_period();
    } else {
      open_ble_window(APP_PERIODIC_ADVERTISING_WINDOW_MS);
    }
  }

  if ((active_connection != INVALID_CONNECTION)
      && !g_protocol_activity_seen
      && (g_connection_guard_deadline != 0u)
      && (sl_sleeptimer_get_tick_count64() >= g_connection_guard_deadline)) {
    uint8_t stale_connection = active_connection;
    (void)sl_bt_connection_close(stale_connection);
    active_connection = INVALID_CONNECTION;
    g_advertising_active = false;
    g_connection_guard_deadline = 0u;
  }

  if (g_display_refresh_pending && (active_connection == INVALID_CONNECTION) && !g_display_refresh_in_progress) {
    bool render_ok;

    g_display_refresh_in_progress = true;
    g_display_refresh_pending = false;
    if (g_app_state.bitmap_enabled) {
      render_ok = solum_display_bitmap_commit();
      g_app_state.bitmap_enabled = false;
    } else {
      render_ok = solum_display_render(&g_app_state);
    }
    if (render_ok) {
      g_app_state.info.display_state = 6u;
      update_display_state_char();
      set_led_mode(APP_LED_MODE_SUCCESS, APP_LED_LATCH_TICKS);
    } else {
      g_app_state.info.display_state = 0xE1u;
      update_display_state_char();
      reset_bitmap_transfer_state();
      set_led_mode(APP_LED_MODE_ERROR, APP_LED_LATCH_TICKS);
    }
    g_display_refresh_in_progress = false;
  }
  if ((g_led_mode != APP_LED_MODE_IDLE)
      && (g_led_latch_deadline != 0u)
      && (sl_sleeptimer_get_tick_count64() >= g_led_latch_deadline)) {
    set_led_mode(APP_LED_MODE_IDLE, 0u);
  }

  if (g_reboot_pending) {
    g_reboot_pending = false;
    sl_bt_system_reboot();
  }
}

void sl_bt_on_event(sl_bt_msg_t *evt)
{
  sl_status_t sc;

  switch (SL_BT_MSG_ID(evt->header)) {
    case sl_bt_evt_system_boot_id:
      active_connection = INVALID_CONNECTION;
      advertising_set_handle = INVALID_HANDLE;
      g_advertising_active = false;
      g_bitmap_transfer_active = false;
      g_display_refresh_pending = false;
      g_display_refresh_in_progress = false;
      g_debug_last_close_reason = 0u;
      memset(&g_debug_last_peer_address, 0, sizeof(g_debug_last_peer_address));
      g_debug_last_peer_address_type = 0u;
      g_debug_last_peer_role = 0u;
      g_debug_last_peer_bonding = 0u;
      g_debug_last_peer_advertiser = INVALID_HANDLE;
      clear_connection_guard();
      g_ble_window_timer_fired = false;
      g_ble_window_timer_running = false;
      g_debug_enabled_caps = 0u;
      set_led_mode(APP_LED_MODE_IDLE, 0u);
      write_identity_attributes();

      sc = sl_bt_gatt_server_enable_capabilities(0xFFFFu);
      app_assert_status(sc);

      sc = sl_bt_gatt_server_get_enabled_capabilities(&g_debug_enabled_caps);
      app_assert_status(sc);

      sc = sl_bt_advertiser_create_set(&advertising_set_handle);
      app_assert_status(sc);

      sc = sl_bt_advertiser_configure(advertising_set_handle, 0u);
      app_assert_status(sc);

      configure_known_cache_bypass_address();

      sc = sl_bt_advertiser_set_timing(advertising_set_handle,
                                       APP_ADVERTISING_INTERVAL_MIN,
                                       APP_ADVERTISING_INTERVAL_MAX,
                                       0,
                                       0);
      app_assert_status(sc);

      open_ble_window(APP_BOOT_ADVERTISING_WINDOW_MS);
      set_led_mode(APP_LED_MODE_IDLE, 0u);
      break;

    case sl_bt_evt_connection_opened_id:
      active_connection = evt->data.evt_connection_opened.connection;
      g_advertising_active = false;
      if (g_ble_window_timer_running) {
        (void)sl_sleeptimer_stop_timer(&g_ble_window_timer);
        g_ble_window_timer_running = false;
      }
      g_ble_window_timer_fired = false;
      g_debug_last_peer_address = evt->data.evt_connection_opened.address;
      g_debug_last_peer_address_type = evt->data.evt_connection_opened.address_type;
      g_debug_last_peer_role = evt->data.evt_connection_opened.role;
      g_debug_last_peer_bonding = evt->data.evt_connection_opened.bonding;
      g_debug_last_peer_advertiser = evt->data.evt_connection_opened.advertiser;
      if ((g_debug_last_peer_address.addr[0] == 0u)
          && (g_debug_last_peer_address.addr[1] == 0u)
          && (g_debug_last_peer_address.addr[2] == 0u)
          && (g_debug_last_peer_address.addr[3] == 0u)
          && (g_debug_last_peer_address.addr[4] == 0u)
          && (g_debug_last_peer_address.addr[5] == 0u)) {
        (void)sl_bt_connection_close(active_connection);
        active_connection = INVALID_CONNECTION;
        break;
      }
      arm_connection_guard();
      if (!g_bitmap_transfer_active) {
        set_led_mode(APP_LED_MODE_IDLE, 0u);
      }
      break;

    case sl_bt_evt_connection_closed_id:
      active_connection = INVALID_CONNECTION;
      g_advertising_active = false;
      g_debug_last_close_reason = evt->data.evt_connection_closed.reason;
      clear_connection_guard();
      if (g_bitmap_transfer_active) {
        reset_bitmap_transfer_state();
        set_led_mode(APP_LED_MODE_ERROR, 0u);
      } else {
        set_led_mode(APP_LED_MODE_IDLE, 0u);
      }
      open_ble_window(APP_POST_DISCONNECT_ADVERTISING_WINDOW_MS);
      break;

    case sl_bt_evt_gatt_server_user_write_request_id:
      if (evt->data.evt_gatt_server_user_write_request.characteristic == gattdb_command_rx) {
        handle_command_write(&evt->data.evt_gatt_server_user_write_request);
      }
      break;

    default:
      break;
  }

  (void)active_connection;
}
