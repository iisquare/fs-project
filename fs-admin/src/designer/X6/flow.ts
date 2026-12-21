import * as X6 from '@antv/x6'
import * as X6VueShape from '@antv/x6-vue-shape'
import FlowEdge from './FlowEdge'
import FlowGroup from './FlowGroup'
import FlowSubprocess, { SubprocessStroke } from './FlowSubprocess'
import FlowGateway from './FlowGateway'
import KGNode from './KGNode.vue'
import FlowNode from './FlowNode.vue'
import AgentNode from './AgentNode.vue'
import SwitchNode from './SwitchNode.vue'

/** 画布适配的冗余边距：连线的圆角、箭头与标签都要落在视口内，四周留出富余空间 */
const FitPadding = 32

/** 连线视图按帧异步渲染，适配时最多等这么多帧再按当前内容区计算 */
const FitRetry = 10

class Flow {

  options: any
  graph: X6.Graph
  dnd: X6.Dnd
  counter: number = 0
  fitVersion: number = 0
  lastConnectionIssue: string = ''

  constructor (container: any, options: any) {
    this.options = Object.assign({}, defaults, options)
    const _this = this
    const graphOptions: any = {
      container,
      background: {
        color: '#F2F7FA',
      },
      grid: this.options.grid,
      mousewheel: {
        enabled: this.options.mousewheel,
        zoomAtMousePosition: true,
        modifiers: 'ctrl',
        minScale: 0.5,
        maxScale: 3
      },
      connecting: {
        router: { name: 'manhattan', args: { padding: 25 } },
        connector: { name: 'rounded', args: { radius: 15 } },
        allowBlank: this.options.allowBlank,
        allowMulti: this.options.allowMulti,
        allowPort: this.options.allowPort,
        allowEdge: this.options.allowEdge,
        allowNode: this.options.allowNode,
        allowLoop: this.options.allowLoop,
        snap: { radius: 15 },
        createEdge () {
          return new FlowEdge()
        },
        validateConnection ({ targetMagnet, sourceCell, targetCell }: any) {
          if (!targetMagnet) return false
          if (_this.subprocess(sourceCell) !== _this.subprocess(targetCell)) return false
          const result = _this.options.validateConnection?.({ sourceCell, targetCell })
          if (false === result) return false
          if (result && 'object' === typeof result && false === result.valid) {
            const key = `${sourceCell?.id ?? ''}->${targetCell?.id ?? ''}:${result.message ?? ''}`
            if (key !== _this.lastConnectionIssue) {
              _this.lastConnectionIssue = key
              _this.options.onConnectionRejected?.(result)
            }
            return false
          }
          _this.lastConnectionIssue = ''
          return true
        }
      },
      highlighting: {
        magnetAdsorbed: { name: 'stroke', args: { attrs: { fill: '#5F95FF', stroke: '#5F95FF' } } }
      },
      autoResize: this.options.autoResize,
      panning: this.options.panning,
      embedding: {
        enabled: true,
        findParent (this: any, { node }: any) {
          const bbox = node.getBBox()
          return this.getNodes().filter((node: any) => {
            if (!(node instanceof FlowGroup) && !(node instanceof FlowSubprocess)) return false
            const targetBBox = node.getBBox()
            return bbox.isIntersectWithRect(targetBBox)
          })
        }
      },
    }
    if (this.options.interacting) {
      // 支持按单元格控制交互（如禁止拖动连线标签）
      const interacting = this.options.interacting
      graphOptions.interacting = (view: any) => Object.assign(
        { edgeLabelMovable: false },
        'function' === typeof interacting ? interacting(view) : interacting,
      )
    }
    this.graph = new X6.Graph(graphOptions)
    this.dnd = new X6.Dnd({
      target: this.graph,
    })
    this.regist().plugin().bindEvent().panning()
  }

  remove (cell: any) {
    this.graph.removeCell(cell.id)
    this.options.onBlankClick()
  }

  panning () {
    this.options.panning && this.graph.enablePanning()
    this.graph.disableRubberband()
    return this
  }

  selecting () {
    this.graph.disablePanning()
    this.graph.enableRubberband()
    return this
  }

  /**
   * 画布适配：把节点与连线整体缩放到视口内，四周留出冗余边距，各画布共用。
   *
   * 与直接用 X6 的 zoomToFit 有三点不同，都是适配踩过的坑：
   * 1. 内容范围取渲染后的连线路径：manhattan 会把连线绕行到节点外侧，折点只保存在视图上，
   *    只看模型几何会把绕行的连线（连带标签）漏在视口外；
   * 2. 视图按帧异步渲染，连线还没渲染出来时算不出折点，按帧重试到就绪再适配；
   * 3. 视口尺寸由 ResizeObserver 写入，分隔面板初次渲染时为 0，此时不计算：
   *    否则退化缩放被 clampScale 夹到 0.01 写进画布，之后再适配也回不来。
   */
  fitting (options: any = {}) {
    const version = ++this.fitVersion
    const padding = undefined === options.padding ? FitPadding : options.padding
    const maxScale = undefined === options.maxScale ? 1 : options.maxScale
    const fit = (retry: number) => {
      if (version !== this.fitVersion) return // 期间又发起过一次适配，以最新一次为准
      const viewport: any = this.graph.options
      if (!(viewport.width > 0) || !(viewport.height > 0)) {
        // 等容器量出尺寸，resize 由 ResizeObserver 触发，等一次即可
        this.graph.once('resize', () => fit(retry))
        return
      }
      if (retry > 0 && this.unrouted()) {
        // 还有连线没渲染出路径，此时算不到绕行折点
        requestAnimationFrame(() => fit(retry - 1))
        return
      }
      const area: any = this.contentArea(padding)
      if (!area || !area.width || !area.height) return
      this.graph.scale(1, 1) // zoomToRect 以当前缩放为基数计算，先复位避免与旧缩放叠加
      this.graph.transform.zoomToRect(area, { maxScale })
    }
    fit(FitRetry)
    return this
  }

  /**
   * 内容区（画布坐标）：节点 + 连线，padding 为四周的冗余边距。
   *
   * 连线优先取渲染后的路径：模型里的边只有两端锚点，绕行折点只存在视图上，
   * 因此不能直接用 graph.getContentArea()（它按模型几何算，不含绕行）。
   */
  contentArea (padding = 0) {
    let area: any = this.graph.getContentArea()
    this.graph.getEdges().forEach((edge: any) => {
      const view: any = this.graph.findViewByCell(edge)
      const rect: any = view && view.path ? view.path.bbox() : null
      if (!rect || (!rect.width && !rect.height)) return
      area = area ? area.union(rect) : rect.clone()
    })
    return area && padding ? area.clone().inflate(padding, padding) : area
  }

  /** 同 contentArea，但换算到图坐标系：导出 toPNG/toSVG 的 viewBox 用的是图坐标 */
  contentBBox (padding = 0) {
    const area: any = this.contentArea(padding)
    return area ? this.graph.localToGraph(area) : area
  }

  /** 是否还有连线没渲染出路由路径：没有路径就取不到绕行折点 */
  unrouted () {
    return this.graph.getEdges().some((edge: any) => {
      const view: any = this.graph.findViewByCell(edge)
      return !view || !view.path
    })
  }

  /**
   * [{ id: '', x: 0, y: 0, label: '', attrs: {}, data: { description: '', ...options } }]
   */
  fromJSON (cells = [], fitting = true) {
    this.graph.fromJSON(cells)
    cells.forEach((cell: any) => {
      if (['flow-edge', 'edge'].indexOf(cell.shape) === -1) {
        if (cell.zIndex > this.counter) this.counter = cell.zIndex
      }
    })
    this.syncCells() // 动态锚点不随图形数据持久化，载入后按节点数据重建
    fitting && this.fitting()
  }

  toJSON () {
    const result = this.graph.toJSON()
    const groupIds: any = []
    result.cells = result.cells.map((cell: any) => {
      const json = this.briefJSON(cell)
      if (['flow-group', 'flow-subprocess'].indexOf(json.shape) !== -1) {
        const node: any = this.graph.getCellById(cell.id)
        Object.assign(json, node.size())
        if (json.shape === 'flow-group') groupIds.push(cell.id)
      }
      return json
    }).filter((json: any) => {
      if (['flow-edge', 'edge'].indexOf(json.shape) === -1) return true
      if (groupIds.indexOf(json.source.cell) !== -1) return false
      if (groupIds.indexOf(json.target.cell) !== -1) return false
      return true
    })
    return result
  }

  toggleGrid (visible: boolean) {
    visible ? this.graph.showGrid() : this.graph.hideGrid()
  }

  startDrag (event: any, widget: any) {
    this.counter++
    const point: any = this.graph.pageToLocal(event.pageX, event.pageY)
    const data: any = Object.assign(widget.options(), {
      name: `${widget.label}_${this.counter}`,
      icon: widget.icon,
      type: widget.type,
      direction: widget.direction,
      description: widget.title,
    })
    // 节点尺寸可由组件自行计算（如条件分支按分支数量决定高度）
    const size: any = widget.size ? widget.size(data) : NodeShapes[widget.shape]
    const metadata: X6.NodeMetadata = {
      shape: widget.shape,
      x: point.x - size.width / 2,
      y: point.y - size.height / 2,
      width: size.width,
      height: size.height,
      zIndex: this.counter,
      data,
    }
    const node: any = this.graph.createNode(metadata)
    this.syncCell(node)
    this.dnd.start(node, event)
    return node
  }

  updateCell (item: any) {
    if (!item || !item.shape) return false
    const cell: any = this.graph.getCellById(item.id)
    if (!cell) return false
    // 先取出数据：传入的就是该单元格自身时（如程序化选中），
    // removeData 之后 item.data 已被清空，直接 setData 会把节点数据抹掉
    const data = item.data
    cell.removeData() // fixed: 事件change:data无法深度监听的问题
    cell.setData(data)
    this.syncCell(cell)
    return true
  }

  /**
   * 同步节点尺寸与动态锚点，具体规则由调用方通过 options.onCellSync 提供
   */
  syncCell (cell: any) {
    if (!cell || !this.options.onCellSync) return false
    return this.options.onCellSync(cell)
  }

  syncCells () {
    this.graph.getNodes().forEach((node: any) => {
      this.syncCell(node)
    })
    return this
  }

  cell2meta (cell: any) {
    const json = cell.toJSON()
    return this.briefJSON(json)
  }

  briefJSON (json: any) {
    const result: any = {
      id: json.id,
      shape: json.shape,
      zIndex: json.zIndex
    }
    if (json.data) result.data = json.data
    if (['flow-edge', 'edge'].indexOf(result.shape) !== -1) {
      Object.assign(result, {
        source: json.source,
        target: json.target
      })
    } else {
      Object.assign(result, {
        x: json.position.x,
        y: json.position.y,
        width: json.size.width,
        height: json.size.height
      })
      if (json.angle) result.angle = json.angle
      if (json.parent) result.parent = json.parent
      if (json.children) result.children = json.children
    }
    return result
  }

  subprocess (node: any): any {
    if (!node) return null
    if (node.parent instanceof FlowSubprocess) return node.parent
    return this.subprocess(node.parent)
  }

  select (cells: X6.Cell | string | (X6.Cell | string)[]): Flow {
    this.graph.resetSelection(cells)
    return this
  }

  highlight (colors: any) {
    for (const id in colors) {
      const color = colors[id]
      if (!color) continue
      const cell: any = this.graph.getCellById(id)
      if (!cell) continue
      switch (cell.shape) {
        case 'edge':
        case 'flow-edge':
          cell.attr({ line: { stroke: color } })
          break
        case 'flow-node':
          cell.attr({ foreignObject: { style: { color: color } } })
          break
        default:
          cell.attr({ text: { fill: color } })
      }
    }
  }

  regist (): Flow { // 需要在处理数据前完成图形注册
    X6.Graph.unregisterNode('flow-node')
    // 流程节点名称位于正下方，保留上、左、右锚点，避免底部锚点与标题重叠。
    X6VueShape.register({ shape: 'flow-node', component: FlowNode, ports: Port3TLR, })
    X6.Graph.unregisterNode('agent-node')
    X6VueShape.register({ shape: 'agent-node', component: AgentNode, ports: Port4TRBL, })
    X6.Graph.unregisterNode('agent-switch')
    X6VueShape.register({ shape: 'agent-switch', component: SwitchNode, ports: { groups: {}, items: [] } })
    X6.Graph.unregisterNode('kg-node')
    // options.ports=false 时不注册连接锚点，用于只读的图探索画布
    X6VueShape.register({
      shape: 'kg-node',
      component: KGNode,
      ports: false === this.options.ports ? { groups: {}, items: [] } : Port4TRBL,
    })

    X6.Graph.unregisterNode('flow-group')
    X6.Graph.registerNode('flow-group', FlowGroup)
    X6.Graph.unregisterNode('flow-subprocess')
    X6.Graph.registerNode('flow-subprocess', { inherit: FlowSubprocess, ports: Port4TRBL, })
    X6.Graph.unregisterNode('flow-gateway')
    X6.Graph.registerNode('flow-gateway', { inherit: FlowGateway, ports: Port4TRBL, })

    X6.Graph.unregisterEdge('flow-edge')
    X6.Graph.registerEdge('flow-edge', FlowEdge)
    X6.Graph.unregisterEdgeTool('circle-source-arrowhead')
    X6.Graph.registerEdgeTool('circle-source-arrowhead', {
      inherit: 'source-arrowhead',
      tagName: 'circle',
      attrs: {
        r: 3,
        fill: '#31d0c6',
        'fill-opacity': 0.3,
        stroke: '#fe854f',
        'stroke-width': 2,
        cursor: 'move'
      }
    })
    X6.Graph.unregisterEdgeTool('circle-target-arrowhead')
    X6.Graph.registerEdgeTool('circle-target-arrowhead', {
      inherit: 'target-arrowhead',
      tagName: 'circle',
      attrs: {
        r: 3,
        fill: '#31d0c6',
        'fill-opacity': 0.3,
        stroke: '#fe854f',
        'stroke-width': 2,
        cursor: 'move'
      }
    })
    return this
  }

  plugin (): Flow {
    this.graph.use(new X6.Export())
    this.graph.use(new X6.Selection({
      enabled: this.options.selection,
    }))
    this.graph.use(new X6.Keyboard({
      enabled: this.options.keyboard,
    }))
    this.options.minimap && this.graph.use(new X6.MiniMap({
      container: this.options.minimap,
    }))
    if (this.options.readonly) return this
    // resizing 支持布尔与函数（按节点判定，如仅容器可缩放）；传对象时按需覆盖 minWidth/minHeight
    const resizing: any = this.options.resizing
    this.graph.use(new X6.Transform({
      resizing: Object.assign({ minWidth: 50, minHeight: 50 },
        resizing && 'object' === typeof resizing ? resizing : { enabled: resizing }),
      rotating: this.options.rotating,
    }))
    this.graph.use(new X6.Snapline({
      enabled: this.options.snapline,
      clean: false,
    }))
    this.graph.use(new X6.Clipboard({
      enabled: this.options.clipboard,
    }))
    this.graph.use(new X6.History({
      enabled: this.options.history,
    }))
    this.options.scroller && this.graph.use(new X6.Scroller({
      enabled: this.options.scroller,
    }))
    return this
  }

  showPorts (ports: any, show: Boolean) {
    for (let i = 0, len = ports.length; i < len; i = i + 1) {
      if ('always' === ports[i].getAttribute('data-anchor')) continue // 常驻锚点不参与悬停显隐
      ports[i].style.visibility = show ? 'visible' : 'hidden'
    }
  }

  bindEvent (): Flow {
    this.graph.bindKey(['ctrl+1', 'meta+1'], () => { // 放大
      const zoom = this.graph.zoom()
      if (zoom < 1.5) { this.graph.zoom(0.1) }
    })
    this.graph.bindKey(['ctrl+2', 'meta+2'], () => { // 缩小
      const zoom = this.graph.zoom()
      if (zoom > 0.5) { this.graph.zoom(-0.1) }
    })
    this.graph.on('node:collapse', ({ e, node } = {} as any) => {
      e.stopPropagation()
      node.toggleCollapse()
      const collapsed = node.isCollapsed()
      if (node instanceof FlowGroup) {
        collapsed ? node.addTransientEdge(this.graph) : node.removeTransientEdge(this.graph)
      }
      const collapse = (parent: any) => {
        const cells = parent.getChildren()
        if (cells) {
          cells.forEach((cell: any) => {
            collapsed ? cell.hide() : cell.show()
            if (cell instanceof FlowGroup || cell instanceof FlowSubprocess) {
              if (!cell.isCollapsed()) collapse(cell)
            }
          })
        }
      }
      collapse(node)
    })
    if (this.options.readonly) return this
    this.graph.bindKey(['meta+c', 'ctrl+c'], () => { // 复制
      const cells = this.graph.getSelectedCells()
      if (cells.length) { this.graph.copy(cells) }
      return false
    })
    this.graph.bindKey(['meta+x', 'ctrl+x'], () => { // 剪切
      const cells = this.graph.getSelectedCells()
      if (cells.length) { this.graph.cut(cells) }
      return false
    })
    this.graph.bindKey(['meta+v', 'ctrl+v'], () => { // 粘贴
      if (!this.graph.isClipboardEmpty()) {
        const cells = this.graph.paste({ offset: 32 })
        this.graph.cleanSelection()
        this.graph.select(cells)
      }
      return false
    })
    this.graph.bindKey(['meta+z', 'ctrl+z'], () => { // 撤销
      if (this.graph.canUndo()) {
        this.graph.undo()
      }
      return false
    })
    this.graph.bindKey(['meta+shift+z', 'ctrl+shift+z'], () => { // 重做
      if (this.graph.canRedo()) {
        this.graph.redo()
      }
      return false
    })
    this.graph.bindKey(['meta+a', 'ctrl+a'], () => { // 全选
      const nodes = this.graph.getNodes()
      if (nodes) { this.graph.select(nodes) }
      return false
    })
    this.graph.bindKey('delete', () => { // 删除
      const cells = this.graph.getSelectedCells()
      if (cells.length) { this.graph.removeCells(cells) }
    })
    this.graph.on('node:mouseenter', () => {
      const ports = this.graph.container.querySelectorAll('.x6-port-body')
      this.showPorts(ports, true)
    })
    this.graph.on('node:mouseleave', () => {
      const ports = this.graph.container.querySelectorAll('.x6-port-body')
      this.showPorts(ports, false)
    })
    this.graph.on('edge:mouseenter', ({ cell } = {} as any) => {
      cell.addTools([
        { name: 'circle-source-arrowhead' },
        { name: 'circle-target-arrowhead' }
      ])
    })
    this.graph.on('edge:mouseleave', ({ cell } = {} as any) => {
      cell.removeTools()
    })
    this.graph.on('edge:connected', (data: any) => {
      if (data.isNew) {
        const extra = this.options.edgeData ? this.options.edgeData(data.edge) : null
        data.edge.setData(Object.assign({ name: '', description: '' }, extra))
      }
      this.options.onEdgeConnected(data)
    })
    this.graph.on('node:added', (data: any) => {
      this.options.onNodeAdded(data)
    })
    this.graph.on('node:embedded', ({ node, currentParent } = {} as any) => {
      if (currentParent) node.setZIndex((currentParent.getZIndex() || 0) + 1)
    })
    this.graph.on('cell:click', (data: any) => {
      if (!data.cell.getData()) return true
      if (this.options.onCellClick(data)) data.e.stopPropagation()
    })
    this.graph.on('cell:dblclick', (data: any) => {
      if (this.options.onCellDoubleClick(data)) data.e.stopPropagation()
    })
    this.graph.on('cell:contextmenu', (data: any) => {
      if (this.options.onCellContextmenu(data)) data.e.stopPropagation()
    })
    this.graph.on('blank:click', (data: any) => {
      if (this.options.onBlankClick(data)) data.e.stopPropagation()
    })
    this.graph.on('blank:dblclick', (data: any) => {
      if (this.options.onBlankDoubleClick(data)) data.e.stopPropagation()
    })
    this.graph.on('blank:contextmenu', (data: any) => {
      if (this.options.onBlankContextmenu(data)) data.e.stopPropagation()
    })
    this.graph.on('edge:selected', (data: any) => {
      switch (data.cell.shape) {
        case 'flow-edge':
          data.edge.attr('line', { stroke: '#5cadf8ff' })
          break
      }
    })
    this.graph.on('edge:unselected', (data: any) => {
      switch (data.cell.shape) {
        case 'flow-edge':
          data.edge.attr('line', { stroke: '#A2B1C3' })
          break
      }
    })
    this.graph.on('node:selected', (data: any) => {
      switch (data.cell.shape) {
        case 'flow-group':
        case 'flow-subprocess':
        case 'flow-gateway':
          data.node.attr('body', { stroke: '#1890ff' })
          break
      }
    })
    this.graph.on('node:unselected', (data: any) => {
      switch (data.cell.shape) {
        case 'flow-group':
          data.node.attr('body', { stroke: 'rgb(34, 36, 42)' })
          break
        case 'flow-subprocess':
          data.node.attr('body', { stroke: SubprocessStroke })
          break
        case 'flow-gateway':
          data.node.attr('body', { stroke: 'rgb(204, 204, 204)' })
          break
      }
    })
    return this
  }

}

const NodeShapes: any = {
  'kg-node': {
    width: 260,
    height: 88,
    offsetX: 130,
    offsetY: 40,
  },
  'flow-node': {
    width: 60,
    height: 60,
    offsetX: 30,
    offsetY: 30,
  },
  'agent-node': {
    width: 220,
    height: 60,
    offsetX: 110,
    offsetY: 30,
  },
  'agent-switch': {
    width: 240,
    height: 96,
    offsetX: 120,
    offsetY: 48,
  },
  'flow-group': {
    width: 300,
    height: 300,
    offsetX: 150,
    offsetY: 150,
  },
  'flow-subprocess': {
    width: 300,
    height: 300,
    offsetX: 150,
    offsetY: 150,
  },
  'flow-gateway': {
    width: 120,
    height: 80,
    offsetX: 60,
    offsetY: 40,
  },
}

const CircleAttr = {
  circle: {
    r: 4,
    magnet: true,
    stroke: '#5F95FF',
    strokeWidth: 1,
    fill: '#fff',
    style: { visibility: 'hidden' }
  }
}

const Port4TRBL = {
  groups: {
    top: { position: 'top', attrs: CircleAttr },
    right: { position: 'right', attrs: CircleAttr },
    bottom: { position: 'bottom', attrs: CircleAttr },
    left: { position: 'left', attrs: CircleAttr }
  },
  items: [
    { id: 'top', group: 'top' },
    { id: 'right', group: 'right' },
    { id: 'bottom', group: 'bottom' },
    { id: 'left', group: 'left' }
  ]
}

const Port2RL = {
  groups: {
    right: { position: 'right', attrs: CircleAttr },
    left: { position: 'left', attrs: CircleAttr }
  },
  items: [
    { id: 'right', group: 'right' },
    { id: 'left', group: 'left' }
  ]
}

const Port3TLR = {
  groups: {
    top: { position: 'top', attrs: CircleAttr },
    right: { position: 'right', attrs: CircleAttr },
    left: { position: 'left', attrs: CircleAttr }
  },
  items: [
    { id: 'top', group: 'top' },
    { id: 'right', group: 'right' },
    { id: 'left', group: 'left' }
  ]
}

const HighlightColor = {
  running: '#409eff', // 正在执行
  success: '#67c23a', // 执行成功
  warning: '#e6a23c', // 跳过/警示
  error: '#f56c6c', // 执行异常
  terminated: '#909399', // 执行中止
}

const defaults = {
  grid: false,
  autoResize: true,
  panning: true,
  readonly: false,
  mousewheel: true,
  resizing: true,
  rotating: true,
  snapline: true,
  clipboard: true,
  keyboard: true,
  selection: true,
  history: true,
  scroller: false,
  allowBlank: false,
  allowMulti: false,
  allowPort: true,
  allowEdge: false,
  allowNode: false,
  allowLoop: false,
  onCellClick ({ e, x, y, cell, view } = {} as any) {},
  onCellDoubleClick ({ e, x, y, cell, view } = {} as any) {},
  onCellContextmenu ({ e, x, y, cell, view } = {} as any) {},
  onBlankClick ({ e, x, y } = {} as any) {},
  onBlankDoubleClick ({ e, x, y } = {} as any) {},
  onBlankContextmenu ({ e, x, y } = {} as any) {},
  onNodeAdded ({ node, index, options } = {} as any) {},
  onEdgeConnected () {},
  onCellSync (cell: any) {},
  interacting: null,
}

export default Object.assign(Flow, {
  defaults,
  X6,
  X6VueShape,
  Port2RL,
  Port4TRBL,
  CircleAttr,
  NodeShapes,
  HighlightColor,
})
