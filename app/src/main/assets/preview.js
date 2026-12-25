Blockly.common.defineBlocksWithJsonArray(blocks);

const ws = Blockly.inject('blocklyDiv', {
    rtl: true,
    renderer: 'zelos',
    readOnly: true,
    scrollbars: false,
    move: {
    scrollbars: false,
    drag: false,
    wheel: false
    },
    zoom: {
    startScale: 0.75,
    controls: false,
    wheel: false,
    pinch: false
    }});

    function loadBlocks(json) {
    //json = JSON.parse(json);
    ws.clear();
    Blockly.serialization.workspaces.load(json, ws);
    Blockly.svgResize(ws);
    ws.zoomToFit();
}
