#include "battery_diag.h"

#include "em_cmu.h"
#include "em_iadc.h"

#define BATTERY_DIAG_REF_MV 1210u
#define BATTERY_DIAG_SUPPLY_DIVIDER 4u
#define BATTERY_DIAG_ADC_MAX 4095u
#define BATTERY_DIAG_TIMEOUT_LOOPS 100000u

uint16_t battery_diag_read_mv(void)
{
  IADC_Init_t init = IADC_INIT_DEFAULT;
  IADC_AllConfigs_t configs = IADC_ALLCONFIGS_DEFAULT;
  IADC_InitSingle_t single = IADC_INITSINGLE_DEFAULT;
  IADC_SingleInput_t input = IADC_SINGLEINPUT_DEFAULT;
  uint32_t loops = BATTERY_DIAG_TIMEOUT_LOOPS;
  IADC_Result_t result;
  uint32_t mv;

  CMU_ClockEnable(cmuClock_IADC0, true);

  configs.configs[0].reference = iadcCfgReferenceInt1V2;
  configs.configs[0].vRef = BATTERY_DIAG_REF_MV;
  single.dataValidLevel = iadcFifoCfgDvl1;
  input.posInput = iadcPosInputAvdd;
  input.negInput = iadcNegInputGnd;

  IADC_reset(IADC0);
  IADC_init(IADC0, &init, &configs);
  IADC_initSingle(IADC0, &single, &input);
  IADC_command(IADC0, iadcCmdStartSingle);

  while ((IADC_getSingleFifoCnt(IADC0) == 0u) && (loops > 0u)) {
    loops--;
  }

  if (loops == 0u) {
    IADC_reset(IADC0);
    CMU_ClockEnable(cmuClock_IADC0, false);
    return 0u;
  }

  result = IADC_pullSingleFifoResult(IADC0);
  IADC_reset(IADC0);
  CMU_ClockEnable(cmuClock_IADC0, false);

  mv = (result.data * BATTERY_DIAG_REF_MV * BATTERY_DIAG_SUPPLY_DIVIDER
        + (BATTERY_DIAG_ADC_MAX / 2u)) / BATTERY_DIAG_ADC_MAX;
  if (mv > 0xFFFFu) {
    mv = 0xFFFFu;
  }
  return (uint16_t)mv;
}
