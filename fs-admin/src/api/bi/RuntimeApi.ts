import base from './Api'

export default {
  restartSpark(data = { confirm: 'RESTART' }, tips = {}) {
    return base.post('/maintain/spark/restart', data, tips)
  },
}
