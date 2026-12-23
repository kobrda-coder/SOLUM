#include "solum_display.h"

#include <ctype.h>
#include <stddef.h>
#include <stdio.h>
#include <stdint.h>
#include <string.h>

#include "em_cmu.h"
#include "em_gpio.h"
#include "sl_udelay.h"

#define PHYSICAL_WIDTH 800u
#define PHYSICAL_HEIGHT 480u
#define PHYSICAL_BYTES_PER_LINE (PHYSICAL_WIDTH / 4u)
#define LOGICAL_WIDTH 480u
#define LOGICAL_HEIGHT 800u

#define DISPLAY_ENABLE_PORT gpioPortA
#define DISPLAY_ENABLE_PIN 0u
#define DISPLAY_MOSI_PORT gpioPortA
#define DISPLAY_MOSI_PIN 3u
#define DISPLAY_SCK_PORT gpioPortA
#define DISPLAY_SCK_PIN 4u
#define DISPLAY_DC_PORT gpioPortA
#define DISPLAY_DC_PIN 6u
#define DISPLAY_RST_PORT gpioPortA
#define DISPLAY_RST_PIN 7u
#define DISPLAY_BUSY_PORT gpioPortA
#define DISPLAY_BUSY_PIN 8u
#define DISPLAY_CS_PORT gpioPortB
#define DISPLAY_CS_PIN 0u

#define EPD_CMD_POWER_OFF 0x02u
#define EPD_CMD_POWER_ON 0x04u
#define EPD_CMD_DEEP_SLEEP 0x07u
#define EPD_CMD_DISPLAY_START_TRANSMISSION_DTM1 0x10u
#define EPD_CMD_DISPLAY_REFRESH 0x12u
#define EPD_CMD_RESOLUTION_SETTING 0x61u
#define DISPLAY_TRACE_MAGIC 0x53424447u

typedef enum {
  PIXEL_BLACK = 0x00u,
  PIXEL_WHITE = 0x01u,
  PIXEL_YELLOW = 0x02u,
  PIXEL_RED = 0x03u,
} display_pixel_t;

typedef struct {
  char ch;
  uint8_t columns[5];
} glyph5x7_t;

static const glyph5x7_t g_font[] = {
  { ' ', { 0x00, 0x00, 0x00, 0x00, 0x00 } },
  { '-', { 0x08, 0x08, 0x08, 0x08, 0x08 } },
  { '.', { 0x00, 0x00, 0x00, 0x18, 0x18 } },
  { ':', { 0x00, 0x18, 0x18, 0x00, 0x18 } },
  { '/', { 0x20, 0x10, 0x08, 0x04, 0x02 } },
  { '0', { 0x3E, 0x51, 0x49, 0x45, 0x3E } },
  { '1', { 0x00, 0x42, 0x7F, 0x40, 0x00 } },
  { '2', { 0x62, 0x51, 0x49, 0x49, 0x46 } },
  { '3', { 0x22, 0x41, 0x49, 0x49, 0x36 } },
  { '4', { 0x18, 0x14, 0x12, 0x7F, 0x10 } },
  { '5', { 0x2F, 0x49, 0x49, 0x49, 0x31 } },
  { '6', { 0x3E, 0x49, 0x49, 0x49, 0x32 } },
  { '7', { 0x01, 0x71, 0x09, 0x05, 0x03 } },
  { '8', { 0x36, 0x49, 0x49, 0x49, 0x36 } },
  { '9', { 0x26, 0x49, 0x49, 0x49, 0x3E } },
  { 'A', { 0x7E, 0x11, 0x11, 0x11, 0x7E } },
  { 'B', { 0x7F, 0x49, 0x49, 0x49, 0x36 } },
  { 'C', { 0x3E, 0x41, 0x41, 0x41, 0x22 } },
  { 'D', { 0x7F, 0x41, 0x41, 0x22, 0x1C } },
  { 'E', { 0x7F, 0x49, 0x49, 0x49, 0x41 } },
  { 'F', { 0x7F, 0x09, 0x09, 0x09, 0x01 } },
  { 'G', { 0x3E, 0x41, 0x49, 0x49, 0x7A } },
  { 'H', { 0x7F, 0x08, 0x08, 0x08, 0x7F } },
  { 'I', { 0x00, 0x41, 0x7F, 0x41, 0x00 } },
  { 'J', { 0x20, 0x40, 0x41, 0x3F, 0x01 } },
  { 'K', { 0x7F, 0x08, 0x14, 0x22, 0x41 } },
  { 'L', { 0x7F, 0x40, 0x40, 0x40, 0x40 } },
  { 'M', { 0x7F, 0x02, 0x0C, 0x02, 0x7F } },
  { 'N', { 0x7F, 0x04, 0x08, 0x10, 0x7F } },
  { 'O', { 0x3E, 0x41, 0x41, 0x41, 0x3E } },
  { 'P', { 0x7F, 0x09, 0x09, 0x09, 0x06 } },
  { 'Q', { 0x3E, 0x41, 0x51, 0x21, 0x5E } },
  { 'R', { 0x7F, 0x09, 0x19, 0x29, 0x46 } },
  { 'S', { 0x46, 0x49, 0x49, 0x49, 0x31 } },
  { 'T', { 0x01, 0x01, 0x7F, 0x01, 0x01 } },
  { 'U', { 0x3F, 0x40, 0x40, 0x40, 0x3F } },
  { 'V', { 0x1F, 0x20, 0x40, 0x20, 0x1F } },
  { 'W', { 0x3F, 0x40, 0x38, 0x40, 0x3F } },
  { 'X', { 0x63, 0x14, 0x08, 0x14, 0x63 } },
  { 'Y', { 0x03, 0x04, 0x78, 0x04, 0x03 } },
  { 'Z', { 0x61, 0x51, 0x49, 0x45, 0x43 } },
  { '?', { 0x02, 0x01, 0x59, 0x09, 0x06 } },
};

static bool g_initialized = false;
static uint32_t g_bitmap_expected_len = 0u;
static uint32_t g_bitmap_written_len = 0u;
static bool g_bitmap_transfer_active = false;
volatile solum_display_trace_t g_solum_display_trace = {
  .magic = DISPLAY_TRACE_MAGIC,
};

static void trace_step(uint32_t step)
{
  g_solum_display_trace.magic = DISPLAY_TRACE_MAGIC;
  g_solum_display_trace.step = step;
}

static void trace_error(uint32_t error)
{
  g_solum_display_trace.last_error = error;
}

static void trace_begin_transfer(void)
{
  g_solum_display_trace.magic = DISPLAY_TRACE_MAGIC;
  g_solum_display_trace.step = 0u;
  g_solum_display_trace.busy_waits = 0u;
  g_solum_display_trace.busy_timeouts = 0u;
  g_solum_display_trace.last_busy_status = 0u;
  g_solum_display_trace.last_error = 0u;
  g_solum_display_trace.bytes_streamed = 0u;
}

static void delay_ms(uint32_t ms)
{
  while (ms-- > 0u) {
    sl_udelay_wait(1000u);
  }
}

static void gpio_write(GPIO_Port_TypeDef port, unsigned int pin, bool high)
{
  if (high) {
    GPIO_PinOutSet(port, pin);
  } else {
    GPIO_PinOutClear(port, pin);
  }
}

static void spi_write_byte(uint8_t value)
{
  for (uint8_t bit = 0u; bit < 8u; bit++) {
    gpio_write(DISPLAY_SCK_PORT, DISPLAY_SCK_PIN, false);
    gpio_write(DISPLAY_MOSI_PORT, DISPLAY_MOSI_PIN, (value & 0x80u) != 0u);
    sl_udelay_wait(1u);
    gpio_write(DISPLAY_SCK_PORT, DISPLAY_SCK_PIN, true);
    sl_udelay_wait(1u);
    value <<= 1u;
  }
  gpio_write(DISPLAY_SCK_PORT, DISPLAY_SCK_PIN, false);
}

static void display_select(bool data_mode)
{
  gpio_write(DISPLAY_DC_PORT, DISPLAY_DC_PIN, data_mode);
  gpio_write(DISPLAY_CS_PORT, DISPLAY_CS_PIN, false);
}

static void display_deselect(void)
{
  gpio_write(DISPLAY_CS_PORT, DISPLAY_CS_PIN, true);
}

static void display_write_command(uint8_t command)
{
  display_select(false);
  spi_write_byte(command);
  display_deselect();
}

static void display_write_command_no_data(uint8_t command)
{
  display_write_command(command);
}

static void display_write_data(const uint8_t *data, size_t len)
{
  display_select(true);
  for (size_t i = 0; i < len; i++) {
    spi_write_byte(data[i]);
  }
  display_deselect();
}

static void display_write_command_with_data(uint8_t command, const uint8_t *data, size_t len)
{
  display_write_command(command);
  if ((data != NULL) && (len > 0u)) {
    display_write_data(data, len);
  }
}

static bool display_wait_ready(uint32_t timeout_ms)
{
  uint32_t original_timeout = timeout_ms;
  g_solum_display_trace.busy_waits++;
  while (timeout_ms-- > 0u) {
    if (GPIO_PinInGet(DISPLAY_BUSY_PORT, DISPLAY_BUSY_PIN) == 1u) {
      g_solum_display_trace.last_busy_status = 1u;
      return true;
    }
    delay_ms(1u);
  }
  g_solum_display_trace.busy_timeouts++;
  g_solum_display_trace.last_busy_status = GPIO_PinInGet(DISPLAY_BUSY_PORT, DISPLAY_BUSY_PIN);
  g_solum_display_trace.last_error = original_timeout;
  return false;
}

static void display_power_pins_init(void)
{
  CMU_ClockEnable(cmuClock_GPIO, true);

  GPIO_PinModeSet(DISPLAY_ENABLE_PORT, DISPLAY_ENABLE_PIN, gpioModePushPull, 0);
  GPIO_PinModeSet(DISPLAY_MOSI_PORT, DISPLAY_MOSI_PIN, gpioModePushPull, 0);
  GPIO_PinModeSet(DISPLAY_SCK_PORT, DISPLAY_SCK_PIN, gpioModePushPull, 0);
  GPIO_PinModeSet(DISPLAY_DC_PORT, DISPLAY_DC_PIN, gpioModePushPull, 1);
  GPIO_PinModeSet(DISPLAY_RST_PORT, DISPLAY_RST_PIN, gpioModePushPull, 1);
  GPIO_PinModeSet(DISPLAY_CS_PORT, DISPLAY_CS_PIN, gpioModePushPull, 1);
  GPIO_PinModeSet(DISPLAY_BUSY_PORT, DISPLAY_BUSY_PIN, gpioModeInput, 1);
}

static void display_activate(void)
{
  gpio_write(DISPLAY_ENABLE_PORT, DISPLAY_ENABLE_PIN, true);
  delay_ms(20u);
}

static void display_reset(void)
{
  trace_step(10u);
  display_activate();
  delay_ms(200u);
  gpio_write(DISPLAY_RST_PORT, DISPLAY_RST_PIN, false);
  delay_ms(40u);
  gpio_write(DISPLAY_RST_PORT, DISPLAY_RST_PIN, true);
  delay_ms(200u);
}


static void display_send_init_sequence(void)
{
  static const uint8_t cmd_00[] = { 0x0F, 0x29 };
  static const uint8_t cmd_06[] = { 0x0F, 0x8B, 0x93, 0xA1 };
  static const uint8_t cmd_41[] = { 0x00 };
  static const uint8_t cmd_50[] = { 0x37 };
  static const uint8_t cmd_60[] = { 0x02, 0x02 };
  static const uint8_t cmd_62[] = { 0x98, 0x98, 0x98, 0x75, 0xCA, 0xB2, 0x98, 0x7E };
  static const uint8_t cmd_65[] = { 0x00, 0x00, 0x00, 0x00 };
  static const uint8_t cmd_e7[] = { 0x1C };
  static const uint8_t cmd_e3[] = { 0x00 };
  static const uint8_t cmd_e9[] = { 0x01 };
  static const uint8_t cmd_30[] = { 0x08 };
  const uint8_t resolution[] = {
    (uint8_t)(PHYSICAL_WIDTH >> 8), (uint8_t)(PHYSICAL_WIDTH & 0xFFu),
    (uint8_t)(PHYSICAL_HEIGHT >> 8), (uint8_t)(PHYSICAL_HEIGHT & 0xFFu),
  };

  trace_step(20u);
  display_write_command_with_data(0x00u, cmd_00, sizeof(cmd_00));
  display_write_command_with_data(0x06u, cmd_06, sizeof(cmd_06));
  display_write_command_with_data(0x41u, cmd_41, sizeof(cmd_41));
  display_write_command_with_data(0x50u, cmd_50, sizeof(cmd_50));
  display_write_command_with_data(0x60u, cmd_60, sizeof(cmd_60));
  display_write_command_with_data(EPD_CMD_RESOLUTION_SETTING, resolution, sizeof(resolution));
  display_write_command_with_data(0x62u, cmd_62, sizeof(cmd_62));
  display_write_command_with_data(0x65u, cmd_65, sizeof(cmd_65));
  display_write_command_with_data(0xE7u, cmd_e7, sizeof(cmd_e7));
  display_write_command_with_data(0xE3u, cmd_e3, sizeof(cmd_e3));
  display_write_command_with_data(0xE9u, cmd_e9, sizeof(cmd_e9));
  display_write_command_with_data(0x30u, cmd_30, sizeof(cmd_30));
  trace_step(30u);
  display_write_command_no_data(EPD_CMD_POWER_ON);
  sl_udelay_wait(500u);
  (void)display_wait_ready(2000u);
  trace_step(40u);
}

static const uint8_t *glyph_for_char(char c)
{
  if ((c >= 'a') && (c <= 'z')) {
    c = (char)toupper((unsigned char)c);
  }

  for (size_t i = 0; i < (sizeof(g_font) / sizeof(g_font[0])); i++) {
    if (g_font[i].ch == c) {
      return g_font[i].columns;
    }
  }

  for (size_t i = 0; i < (sizeof(g_font) / sizeof(g_font[0])); i++) {
    if (g_font[i].ch == '?') {
      return g_font[i].columns;
    }
  }

  return g_font[0].columns;
}

static display_pixel_t pixel_for_mode(app_test_mode_t mode)
{
  switch (mode) {
    case APP_TEST_MODE_BLACK:
      return PIXEL_BLACK;
    case APP_TEST_MODE_WHITE:
      return PIXEL_WHITE;
    case APP_TEST_MODE_RED:
      return PIXEL_RED;
    case APP_TEST_MODE_YELLOW:
      return PIXEL_YELLOW;
    case APP_TEST_MODE_DEMO:
    case APP_TEST_MODE_NORMAL:
    default:
      return PIXEL_WHITE;
  }
}

static display_pixel_t demo_pixel(uint16_t x, uint16_t y)
{
  uint16_t band = (uint16_t)(x / 24u);

  if ((x > 28u) && (x < (LOGICAL_WIDTH - 28u)) && (y > 24u) && (y < (LOGICAL_HEIGHT - 24u))) {
    if ((y < 42u) || (y > (LOGICAL_HEIGHT - 43u))) {
      return PIXEL_BLACK;
    }
  }

  if ((x > 40u) && (x < 120u) && (y > 48u) && (y < 136u)) {
    return PIXEL_BLACK;
  }
  if ((x > 130u) && (x < 220u) && (y > 48u) && (y < 136u)) {
    return PIXEL_RED;
  }
  if ((x > 230u) && (x < 320u) && (y > 48u) && (y < 136u)) {
    return PIXEL_YELLOW;
  }

  switch (band % 4u) {
    case 0u:
      return PIXEL_WHITE;
    case 1u:
      return PIXEL_BLACK;
    case 2u:
      return PIXEL_RED;
    default:
      return PIXEL_YELLOW;
  }
}

static size_t bounded_len(const char *text, size_t limit)
{
  size_t len = 0u;
  while ((len < limit) && (text[len] != '\0')) {
    len++;
  }
  return len;
}

static bool draw_text_line_pixel(const char *text, size_t text_len, uint8_t scale, uint16_t origin_x, uint16_t origin_y, uint16_t x, uint16_t y)
{
  uint16_t glyph_width = (uint16_t)(5u * scale);
  uint16_t glyph_height = (uint16_t)(7u * scale);
  uint16_t spacing = scale;

  if ((y < origin_y) || (y >= (uint16_t)(origin_y + glyph_height))) {
    return false;
  }

  for (size_t i = 0; i < text_len; i++) {
    uint16_t char_x = (uint16_t)(origin_x + i * (glyph_width + spacing));
    const uint8_t *glyph = glyph_for_char(text[i]);

    if ((x < char_x) || (x >= (uint16_t)(char_x + glyph_width))) {
      continue;
    }

    {
      uint16_t local_x = (uint16_t)(x - char_x);
      uint16_t local_y = (uint16_t)(y - origin_y);
      uint8_t glyph_col = (uint8_t)(local_x / scale);
      uint8_t glyph_row = (uint8_t)(local_y / scale);
      uint8_t row_mask = (uint8_t)(1u << (6u - glyph_row));

      if ((glyph_col < 5u) && ((glyph[glyph_col] & row_mask) != 0u)) {
        return true;
      }
    }
  }

  return false;
}

static display_pixel_t status_card_pixel(const app_state_t *state, uint16_t x, uint16_t y)
{
  display_pixel_t bg = PIXEL_WHITE;
  display_pixel_t fg = PIXEL_BLACK;
  char qty_text[APP_PROTOCOL_MAX_RENDER_VALUE_LEN + 1u];
  size_t name_len = bounded_len(state->render_title, APP_PROTOCOL_MAX_RENDER_TITLE_LEN);
  size_t qty_len = bounded_len(state->render_value, APP_PROTOCOL_MAX_RENDER_VALUE_LEN);
  uint8_t name_scale = (name_len > 16u) ? 2u : 3u;
  uint8_t qty_scale = 8u;
  uint16_t name_spacing;
  uint16_t qty_spacing;
  uint16_t name_width;
  uint16_t qty_width;
  uint16_t name_origin_x;
  uint16_t qty_origin_x;
  uint16_t qty_origin_y;

  if (state->render_theme == APP_RENDER_THEME_CRITICAL) {
    bg = PIXEL_RED;
    fg = PIXEL_WHITE;
  } else if (state->render_theme == APP_RENDER_THEME_WARN) {
    bg = PIXEL_YELLOW;
    fg = PIXEL_BLACK;
  }

  if (qty_len > 8u) {
    qty_scale = 4u;
  } else if (qty_len > 6u) {
    qty_scale = 5u;
  } else if (qty_len > 5u) {
    qty_scale = 6u;
  } else if (qty_len > 4u) {
    qty_scale = 7u;
  }

  (void)snprintf(qty_text, sizeof(qty_text), "%s", state->render_value);

  name_spacing = name_scale;
  qty_spacing = qty_scale;
  name_width = (uint16_t)(name_len * (5u * name_scale) + ((name_len > 0u ? name_len - 1u : 0u) * name_spacing));
  qty_width = (uint16_t)(qty_len * (5u * qty_scale) + ((qty_len > 0u ? qty_len - 1u : 0u) * qty_spacing));

  name_origin_x = (name_width < LOGICAL_WIDTH) ? (uint16_t)((LOGICAL_WIDTH - name_width) / 2u) : 4u;
  qty_origin_x = (qty_width < LOGICAL_WIDTH) ? (uint16_t)((LOGICAL_WIDTH - qty_width) / 2u) : 4u;
  qty_origin_y = (qty_scale <= 5u) ? 78u : 58u;

  if (draw_text_line_pixel(state->render_title, name_len, name_scale, name_origin_x, 16u, x, y)) {
    return fg;
  }
  if (draw_text_line_pixel(qty_text, qty_len, qty_scale, qty_origin_x, qty_origin_y, x, y)) {
    return fg;
  }

  return bg;
}


static bool text_pixel_hit(const app_state_t *state, uint16_t x, uint16_t y)
{
  char text_buf[APP_PROTOCOL_MAX_TEXT_LEN + 1u];
  size_t text_len;
  uint8_t scale;
  uint16_t spacing;
  uint16_t glyph_width;
  uint16_t total_width;
  uint16_t origin_x;
  uint16_t origin_y;

  if (state->text[0] == '\0') {
    return false;
  }

  strncpy(text_buf, state->text, sizeof(text_buf) - 1u);
  text_buf[sizeof(text_buf) - 1u] = '\0';
  text_len = bounded_len(text_buf, APP_PROTOCOL_MAX_TEXT_LEN);
  while ((text_len > 0u) && (text_buf[text_len - 1u] == ' ')) {
    text_buf[--text_len] = '\0';
  }
  if (text_len == 0u) {
    return false;
  }

  scale = (text_len <= 10u) ? 3u : 2u;
  spacing = scale;
  glyph_width = (uint16_t)(5u * scale);
  total_width = (uint16_t)(text_len * glyph_width + ((text_len - 1u) * spacing));

  if (total_width > LOGICAL_WIDTH) {
    scale = 2u;
    spacing = scale;
    glyph_width = (uint16_t)(5u * scale);
    total_width = (uint16_t)(text_len * glyph_width + ((text_len - 1u) * spacing));
  }
  if (total_width > LOGICAL_WIDTH) {
    scale = 1u;
    spacing = 1u;
    glyph_width = 5u;
    total_width = (uint16_t)(text_len * glyph_width + ((text_len - 1u) * spacing));
  }

  origin_x = (LOGICAL_WIDTH > total_width) ? (uint16_t)((LOGICAL_WIDTH - total_width) / 2u) : 0u;
  origin_y = (uint16_t)((LOGICAL_HEIGHT - (7u * scale)) / 2u);

  return draw_text_line_pixel(text_buf, text_len, scale, origin_x, origin_y, x, y);
}

static void encode_line(uint8_t *line_out, const app_state_t *state, uint16_t y)
{
  for (uint16_t group = 0u; group < PHYSICAL_BYTES_PER_LINE; group++) {
    uint8_t packed = 0u;

    for (uint8_t pixel_index = 0u; pixel_index < 4u; pixel_index++) {
      uint16_t x = (uint16_t)(group * 4u + pixel_index);
      uint16_t logical_x = y;
      uint16_t logical_y = (uint16_t)(PHYSICAL_WIDTH - 1u - x);
      display_pixel_t pixel = pixel_for_mode(state->test_mode);

      if (state->test_mode == APP_TEST_MODE_NORMAL) {
        if (state->status_card_enabled) {
          pixel = status_card_pixel(state, logical_x, logical_y);
        } else {
          pixel = text_pixel_hit(state, logical_x, logical_y) ? PIXEL_BLACK : PIXEL_WHITE;
        }
      } else if (state->test_mode == APP_TEST_MODE_DEMO) {
        pixel = demo_pixel(logical_x, logical_y);
      }

      packed = (uint8_t)((packed << 2) | ((uint8_t)pixel & 0x03u));
    }

    line_out[group] = packed;
  }
}

static bool display_refresh(const app_state_t *state)
{
  uint8_t line[PHYSICAL_BYTES_PER_LINE];
  uint8_t dummy = 0x00u;
  const uint8_t deep_sleep_arg = 0xA5u;

  trace_begin_transfer();
  display_reset();
  display_send_init_sequence();

  trace_step(50u);
  display_write_command(EPD_CMD_DISPLAY_START_TRANSMISSION_DTM1);
  display_select(true);
  for (uint16_t y = 0u; y < PHYSICAL_HEIGHT; y++) {
    encode_line(line, state, y);
    for (size_t i = 0; i < sizeof(line); i++) {
      spi_write_byte(line[i]);
    }
    g_solum_display_trace.bytes_streamed += sizeof(line);
  }
  display_deselect();

  trace_step(60u);
  display_write_command_with_data(EPD_CMD_DISPLAY_REFRESH, &dummy, 1u);
  delay_ms(2000u);
  if (!display_wait_ready(50000u)) {
    trace_error(0xE1000012u);
    return false;
  }

  trace_step(70u);
  delay_ms(500u);
  display_write_command_with_data(EPD_CMD_POWER_OFF, &dummy, 1u);
  delay_ms(500u);
  (void)display_wait_ready(2000u);
  display_write_command_with_data(EPD_CMD_DEEP_SLEEP, &deep_sleep_arg, 1u);
  delay_ms(100u);
  gpio_write(DISPLAY_ENABLE_PORT, DISPLAY_ENABLE_PIN, false);
  g_solum_display_trace.refresh_count++;
  trace_step(80u);
  return true;
}

void solum_display_init(void)
{
  if (g_initialized) {
    return;
  }

  display_power_pins_init();
  g_initialized = true;
}

bool solum_display_render(const app_state_t *state)
{
  if (state == NULL) {
    return false;
  }

  solum_display_init();
  return display_refresh(state);
}

bool solum_display_bitmap_begin(uint16_t width, uint16_t height, uint32_t data_len)
{
  solum_display_init();

  if ((width != LOGICAL_WIDTH) || (height != LOGICAL_HEIGHT) || (data_len != APP_BITMAP_BUFFER_SIZE)) {
    return false;
  }

  trace_begin_transfer();
  display_reset();
  display_send_init_sequence();

  trace_step(100u);
  display_write_command(EPD_CMD_DISPLAY_START_TRANSMISSION_DTM1);
  g_bitmap_expected_len = data_len;
  g_bitmap_written_len = 0u;
  g_bitmap_transfer_active = true;
  return true;
}

bool solum_display_bitmap_write(uint32_t offset, const uint8_t *data, uint16_t len)
{
  if (!g_bitmap_transfer_active || (data == NULL) || (len == 0u)) {
    return false;
  }
  if (offset != g_bitmap_written_len) {
    return false;
  }
  if ((uint32_t)offset + (uint32_t)len > (uint32_t)g_bitmap_expected_len) {
    return false;
  }

  display_write_data(data, len);
  g_bitmap_written_len += len;
  g_solum_display_trace.bytes_streamed += len;
  return true;
}

bool solum_display_bitmap_is_complete(void)
{
  return g_bitmap_transfer_active && (g_bitmap_written_len == g_bitmap_expected_len) && (g_bitmap_expected_len == APP_BITMAP_BUFFER_SIZE);
}

bool solum_display_bitmap_commit(void)
{
  uint8_t dummy = 0x00u;
  const uint8_t deep_sleep_arg = 0xA5u;

  if (!solum_display_bitmap_is_complete()) {
    trace_error(0xE2000001u);
    return false;
  }

  trace_step(110u);
  display_write_command_with_data(EPD_CMD_DISPLAY_REFRESH, &dummy, 1u);
  delay_ms(2000u);
  if (!display_wait_ready(50000u)) {
    trace_error(0xE2000012u);
    return false;
  }

  trace_step(120u);
  delay_ms(500u);
  display_write_command_with_data(EPD_CMD_POWER_OFF, &dummy, 1u);
  delay_ms(500u);
  (void)display_wait_ready(2000u);
  display_write_command_with_data(EPD_CMD_DEEP_SLEEP, &deep_sleep_arg, 1u);
  delay_ms(100u);
  gpio_write(DISPLAY_ENABLE_PORT, DISPLAY_ENABLE_PIN, false);
  g_bitmap_transfer_active = false;
  g_bitmap_expected_len = 0u;
  g_bitmap_written_len = 0u;
  g_solum_display_trace.refresh_count++;
  trace_step(130u);
  return true;
}

void solum_display_bitmap_clear(void)
{
  if (g_bitmap_transfer_active) {
    const uint8_t deep_sleep_arg = 0xA5u;
    display_write_command_with_data(EPD_CMD_DEEP_SLEEP, &deep_sleep_arg, 1u);
    gpio_write(DISPLAY_ENABLE_PORT, DISPLAY_ENABLE_PIN, false);
  }
  g_bitmap_transfer_active = false;
  g_bitmap_expected_len = 0u;
  g_bitmap_written_len = 0u;
}
