const cGenerator = new Blockly.Generator('C');
const Order = {
  ATOMIC: 0,
  MEMBER: 1,
  FUNCTION_CALL: 2,
  INCREMENT: 3,
  DECREMENT: 3,
  BITWISE_NOT: 4,
  UNARY_PLUS: 4,
  UNARY_NEGATION: 4,
  LOGICAL_NOT: 4,
  MULTIPLICATION: 5,
  DIVISION: 5,
  MODULUS: 5,
  ADDITION: 6,
  SUBTRACTION: 6,
  RELATIONAL: 8,
  EQUALITY: 9,
  LOGICAL_AND: 13,
  LOGICAL_OR: 14,
  ASSIGNMENT: 16,
  NONE: 99
};

// סדר הפינים בפורט: גראונד, מתח, פין 1, פין 2
const PORTS_PINS = {
  port1: {pin1: 15, pin2: 17},
  port2: {pin1: 14, pin2: 16}
}

let selectedPorts = {port1: '', port2: ''}; //מילון החיישנים שמחוברים לכל פורט

cGenerator.init = function(workspace) { // איפוס ויצירת משתנים
  this.definitions_ = Object.create(null);
  this.setups_ = Object.create(null);
  this.loopStarts_ = Object.create(null);
};

cGenerator.scrub_ = function (block, code, opt_thisOnly) { //ברירת מחדל
  const nextBlock = block.nextConnection && block.nextConnection.targetBlock();
  if (nextBlock && !opt_thisOnly) {
    return code + '\n' + cGenerator.blockToCode(nextBlock);
  }
  return code;
};

cGenerator.finish = function (code) { // אוסף הכל לקוד סופי
  const definitions = Object.values(this.definitions_).join('\n');
  const setups = Object.values(this.setups_).join('\n  ');
  const loopStarts = Object.values(this.loopStarts_).join('\n  ');

  return `${definitions}

  void setup() {
  ${setups}
}

  void loop() {
  ${loopStarts}
  ${code}
}
`;
};



// -------------------------הגנרטורים לכל בלוק-------------------------

cGenerator.forBlock['text'] = function (block) {
  const text = block.getFieldValue('NAME');
  return [JSON.stringify(text), Order.ATOMIC];
}
cGenerator.forBlock['connect'] = function (block) {
  const part1 = cGenerator.valueToCode(block, 'VALUE1');
  const part2 = cGenerator.valueToCode(block, 'VALUE2');

const connectfunc = cGenerator.provideFunction_('connectfunc', 
  `
    #include <string.h>

    static char __str_buf[64];

    char* connectfunc(const char* s1, const char* s2) {
      __str_buf[0] = '\\0';
      strncat(__str_buf, s1, sizeof(__str_buf) - 1);
      strncat(__str_buf, s2, sizeof(__str_buf) - strlen(__str_buf) - 1);
      return __str_buf;
    }
    `
);

const code = `${connectfunc}(${part1}, ${part2})`;
  return [code, Order.ATOMIC];
} // לא מוכן
cGenerator.forBlock['compare'] = function (block) {
  const OPERATORS = {
    'greater': '>',
    'lesser': '<',
    'lesserequal': '<=',
    'graterequal': '>=',
    'equal': '=='
  };

  const opKey = block.getFieldValue('operation');
  const op = OPERATORS[opKey] || '==';

  const order = (op === '==') 
    ? Order.EQUALITY 
    : Order.RELATIONAL;

  const leftValue = cGenerator.valueToCode(block, 'compare', order) || '0';
  const rightNumber = block.getFieldValue('number');

  const code = `${leftValue} ${op} ${rightNumber}`;
  return [code, order];

}
cGenerator.forBlock['or'] = function (block) {
  const part1 = cGenerator.valueToCode(block, 'STATMENT1', Order.LOGICAL_OR) || 'false';
  const part2 = cGenerator.valueToCode(block, 'STATMENT2', Order.LOGICAL_OR) || 'false';
  return [`${part1} || ${part2}`, Order.LOGICAL_OR];
}
cGenerator.forBlock['and'] = function (block) {
  const part1 = cGenerator.valueToCode(block, 'STATMENT1', Order.LOGICAL_AND) || 'false';
  const part2 = cGenerator.valueToCode(block, 'STATMENT2', Order.LOGICAL_AND) || 'false';
  return [`${part1} && ${part2}`, Order.LOGICAL_AND];
}
cGenerator.forBlock['delay'] = function (block) {
  const delay = block.getFieldValue('delay') * 1000;
  return `delay(${delay});`
}
cGenerator.forBlock['if_then'] = function (block) {
  const condition = cGenerator.valueToCode(block, 'CONDITION', Order.ATOMIC) || false;
  const statement = cGenerator.statementToCode(block, 'STATEMENT', Order.ATOMIC) || '';

  return `if (${condition}) {\n${statement}\n}\n`;

}
cGenerator.forBlock['if_then_else'] = function (block) {
  const condition = cGenerator.valueToCode(block, 'CONDITION', Order.ATOMIC) || false;
  const statement = cGenerator.statementToCode(block, 'STATEMENT', Order.ATOMIC) || '';
  const else_statement = cGenerator.statementToCode(block, 'ELSE', Order.ATOMIC) || '';

  return `if (${condition}) {\n${statement}\n} else {\n${else_statement}\n}\n`;

}
cGenerator.forBlock['for_loop'] = function (block) {
  const repetitions = block.getFieldValue('ITERATE');
  const statement = cGenerator.statementToCode(block, 'STATMENT');

  return `for (int i = 0; i < ${repetitions}; i++) {\n${statement}\n}\n`;
}
cGenerator.forBlock['while_loop'] = function (block) {
  const condition = cGenerator.valueToCode(block, 'CONDITION', Order.ATOMIC) || 'false';
  const statement = cGenerator.statementToCode(block, 'STATMENT');

  return `while (${condition}) {\n${statement}\n}\n`;
}
cGenerator.forBlock['print'] = function (block) {
  const text = cGenerator.valueToCode(block, 'PRINT', Order.ATOMIC) || '""';

  return `USBSerial_println(${text});\nUSBSerial_flush();`;
}
cGenerator.forBlock['available'] = function (block) {
  enableSerialReader();
  return ['__msg_ready', Order.ATOMIC];
}
cGenerator.forBlock['read'] = function (block) {
  enableSerialReader();
  return ['__last_msg', Order.ATOMIC];
}
cGenerator.forBlock['compare_text'] = function (block) {
  cGenerator.definitions_['include_string'] = '#include <string.h>';
  const text1 = cGenerator.valueToCode(block, 'TEXT1', Order.ATOMIC) || '""';
  const text2 = cGenerator.valueToCode(block, 'TEXT2', Order.ATOMIC) || '""';

  return [`(strcmp(${text1}, ${text2}) == 0)`, Order.EQUALITY];
};
cGenerator.forBlock['led_on'] = function (block) {
    const color = block.getFieldValue('COLOR');
    setupLed();
    if (color == 'RED') {
        return 'digitalWrite(red_pin, HIGH);'
    } else {
        return 'digitalWrite(green_pin, HIGH);'
    }
}
cGenerator.forBlock['led_off'] = function (block) {
        return 'digitalWrite(red_pin, LOW);\ndigitalWrite(green_pin, LOW);'
}

//-------------------פונקציות עזר-----------------------
function enableSerialReader() {
  cGenerator.definitions_['include_string'] = '#include <string.h>';
  cGenerator.definitions_['serial_reader'] = `
#define __RX_SIZE 32
static char __rx_buf[__RX_SIZE];
static char __last_msg[__RX_SIZE];
static uint8_t __rx_idx = 0;
static uint8_t __msg_ready = 0;

void __usb_update() {
  __msg_ready = 0;
  __last_msg[0] = '\\0';

  while (USBSerial_available()) {
    char c = USBSerial_read();
    if (c == '\\n' || c == '\\r') {
      if (__rx_idx > 0) {
        __rx_buf[__rx_idx] = '\\0';
        strcpy(__last_msg, __rx_buf);
        __msg_ready = 1;
        __rx_idx = 0;
        break; 
      }
    } else if (__rx_idx < __RX_SIZE - 1) {
      __rx_buf[__rx_idx++] = c;
    }
  }
}`;

  cGenerator.loopStarts_['usb_update'] = '__usb_update();';
}

window.setPorts = function(port1Sensor, port2Sensor) { //קוראים לפעולה מהג'אבה כדי להגיד איפה מחוברים החיישנים
  selectedPorts.port1 = port1Sensor || '';
  selectedPorts.port2 = port2Sensor || '';
}

function getSensorPort(sensor) {
  if (selectedPorts.port1 == sensor) {
    return PORTS_PINS.port1;
  }
  if (selectedPorts.port2 == sensor) {
    return PORTS_PINS.port2;
  }
  return null;
}

function setupLed() {
  const port = getSensorPort('led');

  cGenerator.definitions_['red_pin'] = `#define red_pin ${port.pin2}`;
  cGenerator.definitions_['green_pin'] = `#define green_pin ${port.pin1}`;
  cGenerator.setups_['red_pinmode'] = `pinMode(red_pin, OUTPUT);`;
  cGenerator.setups_['green_pinmode'] = `pinMode(green_pin, OUTPUT);`;
  cGenerator.setups_['red_setlow'] = `digitalWrite(red_pin, LOW);`;
  cGenerator.setups_['green_setlow'] = `digitalWrite(green_pin, LOW);`;
}
